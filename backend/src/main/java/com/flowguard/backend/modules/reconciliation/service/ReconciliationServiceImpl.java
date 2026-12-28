package com.flowguard.backend.modules.reconciliation.service;

import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ReconciliationReportStatus;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.service.ProviderGatewayService;
import com.flowguard.backend.modules.provider.spi.ProviderLedgerRecord;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationDiscrepancyResponse;
import com.flowguard.backend.modules.reconciliation.dto.ReconciliationReportResponse;
import com.flowguard.backend.modules.reconciliation.dto.ResolveDiscrepancyRequest;
import com.flowguard.backend.modules.reconciliation.dto.RunReconciliationRequest;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationRecord;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationReport;
import com.flowguard.backend.modules.reconciliation.repository.ReconciliationRecordRepository;
import com.flowguard.backend.modules.reconciliation.repository.ReconciliationReportRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.service.TransactionEventService;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-way O(N + M) Transaction Reconciliation Engine comparing internal FlowGuard
 * transactions against simulated payment-provider ledger snapshots across ID, amount,
 * currency, and status.
 */
@Service
public class ReconciliationServiceImpl implements ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationServiceImpl.class);
    private static final Set<TransactionStatus> RECONCILABLE_STATUSES = Set.of(
            TransactionStatus.PROCESSING,
            TransactionStatus.SUCCESS,
            TransactionStatus.FAILED,
            TransactionStatus.PENDING,
            TransactionStatus.RECONCILIATION_REQUIRED);
    private static final Set<ReconciliationStatus> RESOLUTION_STATUSES = Set.of(
            ReconciliationStatus.RESOLVED_SUCCESS,
            ReconciliationStatus.RESOLVED_FAILED,
            ReconciliationStatus.ESCALATED);

    private final TransactionRepository transactionRepository;
    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderGatewayService providerGatewayService;
    private final ReconciliationReportRepository reconciliationReportRepository;
    private final ReconciliationRecordRepository reconciliationRecordRepository;
    private final TransactionEventService transactionEventService;
    private final AuditLogService auditLogService;
    private final Clock clock;

    public ReconciliationServiceImpl(
            TransactionRepository transactionRepository,
            PaymentProviderRepository paymentProviderRepository,
            ProviderGatewayService providerGatewayService,
            ReconciliationReportRepository reconciliationReportRepository,
            ReconciliationRecordRepository reconciliationRecordRepository,
            TransactionEventService transactionEventService,
            AuditLogService auditLogService,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerGatewayService = providerGatewayService;
        this.reconciliationReportRepository = reconciliationReportRepository;
        this.reconciliationRecordRepository = reconciliationRecordRepository;
        this.transactionEventService = transactionEventService;
        this.auditLogService = auditLogService;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ReconciliationReportResponse runReconciliation(RunReconciliationRequest request) {
        String providerCodeFilter = (request != null && request.providerCode() != null && !request.providerCode().isBlank())
                ? request.providerCode().trim()
                : null;
        Instant windowStart = request != null ? request.windowStart() : null;
        Instant windowEnd = request != null ? request.windowEnd() : null;
        String triggeredBy = (request != null && request.actor() != null && !request.actor().isBlank())
                ? request.actor().trim()
                : "RECONCILIATION_ENGINE";

        if (windowStart != null && windowEnd != null && windowStart.isAfter(windowEnd)) {
            throw new BadRequestException("windowStart cannot be after windowEnd");
        }

        List<PaymentProvider> targetProviders = resolveTargetProviders(providerCodeFilter);
        Instant executedAt = Instant.now(clock);
        String correlationId = resolveCorrelationId();

        // 1. Fetch internal transactions in scope (excluding unsubmitted CREATED records)
        List<Transaction> internalTransactions = fetchInternalTransactions(providerCodeFilter, windowStart, windowEnd);
        Map<UUID, Transaction> internalById = new LinkedHashMap<>();
        BigDecimal totalInternalAmount = BigDecimal.ZERO;
        for (Transaction tx : internalTransactions) {
            internalById.put(tx.getId(), tx);
            totalInternalAmount = totalInternalAmount.add(tx.getAmount());
        }

        // 2. Fetch simulated provider settlement records across target providers
        List<ProviderLedgerRecord> providerRecords = new ArrayList<>();
        for (PaymentProvider provider : targetProviders) {
            providerRecords.addAll(
                    providerGatewayService.fetchProviderRecords(provider.getCode(), windowStart, windowEnd));
        }
        Map<UUID, ProviderLedgerRecord> providerById = new LinkedHashMap<>();
        BigDecimal totalProviderAmount = BigDecimal.ZERO;
        for (ProviderLedgerRecord pr : providerRecords) {
            if (pr.transactionId() != null) {
                providerById.put(pr.transactionId(), pr);
            }
            if (pr.amount() != null) {
                totalProviderAmount = totalProviderAmount.add(pr.amount());
            }
        }

        // 3. Two-way comparison across ID, amount, currency, and status
        int matchedCount = 0;
        int missingInProviderCount = 0;
        int missingInternallyCount = 0;
        int amountMismatchCount = 0;
        int currencyMismatchCount = 0;
        int statusMismatchCount = 0;
        BigDecimal totalDiscrepancyAmount = BigDecimal.ZERO;
        List<ReconciliationRecord> discrepancies = new ArrayList<>();

        // Pass 1: Internal -> Provider
        for (Transaction tx : internalTransactions) {
            ProviderLedgerRecord pr = providerById.get(tx.getId());
            if (pr == null) {
                missingInProviderCount++;
                totalDiscrepancyAmount = totalDiscrepancyAmount.add(tx.getAmount());

                String reason = "Internal transaction " + tx.getReferenceCode()
                        + " (status=" + tx.getStatus() + ", amount=" + tx.getAmount() + " " + tx.getCurrency()
                        + ") is missing from provider " + tx.getPaymentProvider().getCode() + " ledger";

                ReconciliationRecord rec = buildDiscrepancyRecord(
                        tx,
                        DiscrepancyType.MISSING_IN_PROVIDER,
                        tx.getPaymentProvider().getCode(),
                        tx.getProviderTransactionRef(),
                        tx.getStatus(),
                        null,
                        tx.getAmount(),
                        null,
                        tx.getCurrency(),
                        null,
                        reason,
                        executedAt);
                discrepancies.add(rec);
                markTransactionForReconciliation(tx, DiscrepancyType.MISSING_IN_PROVIDER, reason, correlationId, executedAt);
                continue;
            }

            boolean amountMismatch = pr.amount() == null || tx.getAmount().compareTo(pr.amount()) != 0;
            boolean currencyMismatch = pr.currency() == null || !tx.getCurrency().equalsIgnoreCase(pr.currency());
            boolean statusMismatch = pr.status() == null || tx.getStatus() != pr.status();

            if (!amountMismatch && !currencyMismatch && !statusMismatch) {
                matchedCount++;
                continue;
            }

            List<String> reasons = new ArrayList<>();
            int mismatchDimensions = 0;
            if (amountMismatch) {
                amountMismatchCount++;
                mismatchDimensions++;
                reasons.add("amount mismatch (internal=" + tx.getAmount() + ", provider=" + pr.amount() + ")");
            }
            if (currencyMismatch) {
                currencyMismatchCount++;
                mismatchDimensions++;
                reasons.add("currency mismatch (internal=" + tx.getCurrency() + ", provider=" + pr.currency() + ")");
            }
            if (statusMismatch) {
                statusMismatchCount++;
                mismatchDimensions++;
                reasons.add("status mismatch (internal=" + tx.getStatus() + ", provider=" + pr.status() + ")");
            }

            DiscrepancyType type;
            if (mismatchDimensions > 1) {
                type = DiscrepancyType.MULTIPLE_MISMATCHES;
            } else if (amountMismatch) {
                type = DiscrepancyType.AMOUNT_MISMATCH;
            } else if (currencyMismatch) {
                type = DiscrepancyType.CURRENCY_MISMATCH;
            } else {
                type = DiscrepancyType.STATUS_MISMATCH;
            }

            BigDecimal delta = amountMismatch && pr.amount() != null
                    ? tx.getAmount().subtract(pr.amount()).abs()
                    : tx.getAmount();
            totalDiscrepancyAmount = totalDiscrepancyAmount.add(delta);

            String reason = "Discrepancy on " + tx.getReferenceCode() + ": " + String.join("; ", reasons);
            ReconciliationRecord rec = buildDiscrepancyRecord(
                    tx,
                    type,
                    tx.getPaymentProvider().getCode(),
                    pr.providerReference(),
                    tx.getStatus(),
                    pr.status(),
                    tx.getAmount(),
                    pr.amount(),
                    tx.getCurrency(),
                    pr.currency(),
                    reason,
                    executedAt);
            discrepancies.add(rec);
            markTransactionForReconciliation(tx, type, reason, correlationId, executedAt);
        }

        // Pass 2: Provider -> Internal (detect orphan records missing internally)
        for (ProviderLedgerRecord pr : providerRecords) {
            if (pr.transactionId() != null && internalById.containsKey(pr.transactionId())) {
                continue;
            }
            missingInternallyCount++;
            BigDecimal providerAmt = pr.amount() != null ? pr.amount() : BigDecimal.ZERO;
            totalDiscrepancyAmount = totalDiscrepancyAmount.add(providerAmt);

            String extRef = pr.providerReference() != null ? pr.providerReference() : pr.referenceCode();
            String reason = "Provider " + pr.providerCode() + " reported record (ref=" + extRef
                    + ", txId=" + pr.transactionId() + ", status=" + pr.status()
                    + ", amount=" + providerAmt + " " + pr.currency()
                    + ") with no matching internal transaction";

            ReconciliationRecord orphan = buildDiscrepancyRecord(
                    null,
                    DiscrepancyType.MISSING_INTERNALLY,
                    pr.providerCode(),
                    extRef,
                    TransactionStatus.RECONCILIATION_REQUIRED,
                    pr.status(),
                    BigDecimal.ZERO,
                    providerAmt,
                    null,
                    pr.currency(),
                    reason,
                    executedAt);
            discrepancies.add(orphan);

            auditLogService.record(
                    triggeredBy,
                    "RECONCILIATION_ORPHAN_PROVIDER_RECORD",
                    "ReconciliationRecord",
                    pr.transactionId(),
                    correlationId,
                    Map.of(
                            "providerCode", String.valueOf(pr.providerCode()),
                            "externalReference", String.valueOf(extRef),
                            "providerAmount", providerAmt.toPlainString(),
                            "providerStatus", String.valueOf(pr.status())),
                    executedAt);
        }

        // 4. Persist report & linked discrepancy records
        int discrepancyCount = discrepancies.size();
        ReconciliationReportStatus reportStatus = discrepancyCount == 0
                ? ReconciliationReportStatus.COMPLETED
                : ReconciliationReportStatus.COMPLETED_WITH_DISCREPANCIES;

        ReconciliationReport report = reconciliationReportRepository.save(new ReconciliationReport(
                providerCodeFilter,
                windowStart,
                windowEnd,
                reportStatus,
                internalTransactions.size(),
                providerRecords.size(),
                matchedCount,
                discrepancyCount,
                missingInProviderCount,
                missingInternallyCount,
                amountMismatchCount,
                currencyMismatchCount,
                statusMismatchCount,
                totalInternalAmount,
                totalProviderAmount,
                totalDiscrepancyAmount,
                triggeredBy,
                correlationId,
                executedAt));

        List<ReconciliationRecord> savedDiscrepancies = new ArrayList<>();
        for (ReconciliationRecord rec : discrepancies) {
            rec.setReport(report);
            savedDiscrepancies.add(reconciliationRecordRepository.save(rec));
        }

        // 5. Record run-level audit trail
        Map<String, Object> auditMeta = new LinkedHashMap<>();
        auditMeta.put("reportId", report.getId().toString());
        auditMeta.put("providerCode", providerCodeFilter != null ? providerCodeFilter : "ALL");
        auditMeta.put("status", reportStatus.name());
        auditMeta.put("totalInternalRecords", internalTransactions.size());
        auditMeta.put("totalProviderRecords", providerRecords.size());
        auditMeta.put("matchedCount", matchedCount);
        auditMeta.put("discrepancyCount", discrepancyCount);
        auditMeta.put("totalDiscrepancyAmount", totalDiscrepancyAmount.toPlainString());

        auditLogService.record(
                triggeredBy,
                "RECONCILIATION_RUN_COMPLETED",
                "ReconciliationReport",
                report.getId(),
                correlationId,
                auditMeta,
                executedAt);

        log.info(
                "Reconciliation report id={} provider={} internal={} providerRecs={} matched={} discrepancies={}",
                report.getId(),
                providerCodeFilter != null ? providerCodeFilter : "ALL",
                internalTransactions.size(),
                providerRecords.size(),
                matchedCount,
                discrepancyCount);

        List<ReconciliationDiscrepancyResponse> discrepancyDtos = savedDiscrepancies.stream()
                .map(ReconciliationDiscrepancyResponse::fromEntity)
                .toList();
        return ReconciliationReportResponse.detailed(report, discrepancyDtos);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReconciliationReportResponse> listReports(String providerCode) {
        List<ReconciliationReport> reports = (providerCode != null && !providerCode.isBlank())
                ? reconciliationReportRepository.findByProviderCodeOrderByExecutedAtDesc(providerCode.trim())
                : reconciliationReportRepository.findAllByOrderByExecutedAtDesc();
        return reports.stream()
                .map(ReconciliationReportResponse::summary)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ReconciliationReportResponse getReportById(UUID reportId) {
        ReconciliationReport report = reconciliationReportRepository.findById(reportId)
                .orElseThrow(() -> new ResourceNotFoundException("ReconciliationReport", reportId));
        List<ReconciliationDiscrepancyResponse> discrepancies = reconciliationRecordRepository
                .findByReportIdOrderByFlaggedAtAsc(reportId).stream()
                .map(ReconciliationDiscrepancyResponse::fromEntity)
                .toList();
        return ReconciliationReportResponse.detailed(report, discrepancies);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReconciliationDiscrepancyResponse> listDiscrepancies(
            ReconciliationStatus status,
            DiscrepancyType discrepancyType,
            String providerCode,
            UUID transactionId) {
        Specification<ReconciliationRecord> spec = (root, query, cb) -> {
            if (query != null && !Long.class.equals(query.getResultType())) {
                root.fetch("transaction", JoinType.LEFT);
                root.fetch("report", JoinType.LEFT);
            }
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (discrepancyType != null) {
                predicates.add(cb.equal(root.get("discrepancyType"), discrepancyType));
            }
            if (providerCode != null && !providerCode.isBlank()) {
                predicates.add(cb.equal(cb.upper(root.get("providerCode")), providerCode.trim().toUpperCase()));
            }
            if (transactionId != null) {
                predicates.add(cb.equal(root.get("transaction").get("id"), transactionId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        return reconciliationRecordRepository
                .findAll(spec, Sort.by(Sort.Direction.DESC, "flaggedAt")).stream()
                .map(ReconciliationDiscrepancyResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ReconciliationDiscrepancyResponse getDiscrepancyById(UUID discrepancyId) {
        ReconciliationRecord record = reconciliationRecordRepository.findWithDetailsById(discrepancyId)
                .orElseThrow(() -> new ResourceNotFoundException("ReconciliationRecord", discrepancyId));
        return ReconciliationDiscrepancyResponse.fromEntity(record);
    }

    @Override
    @Transactional
    public ReconciliationDiscrepancyResponse resolveDiscrepancy(
            UUID discrepancyId, ResolveDiscrepancyRequest request) {
        if (!RESOLUTION_STATUSES.contains(request.resolutionStatus())) {
            throw new BadRequestException(
                    "resolutionStatus must be one of " + RESOLUTION_STATUSES);
        }

        ReconciliationRecord record = reconciliationRecordRepository.findWithDetailsById(discrepancyId)
                .orElseThrow(() -> new ResourceNotFoundException("ReconciliationRecord", discrepancyId));
        if (record.getStatus() == ReconciliationStatus.RESOLVED_SUCCESS
                || record.getStatus() == ReconciliationStatus.RESOLVED_FAILED) {
            throw new BadRequestException("Discrepancy " + discrepancyId + " is already resolved");
        }

        Instant now = Instant.now(clock);
        String actor = (request.actor() != null && !request.actor().isBlank())
                ? request.actor().trim()
                : "OPERATOR";
        String correlationId = resolveCorrelationId();

        record.setStatus(request.resolutionStatus());
        record.setResolutionNotes(request.resolutionNotes().trim());
        if (request.resolutionStatus() != ReconciliationStatus.ESCALATED) {
            record.setResolvedAt(now);
        }
        ReconciliationRecord savedRecord = reconciliationRecordRepository.save(record);

        Transaction tx = savedRecord.getTransaction();
        if (tx != null && tx.getStatus() == TransactionStatus.RECONCILIATION_REQUIRED) {
            TransactionStatus targetStatus = switch (request.resolutionStatus()) {
                case RESOLVED_SUCCESS -> TransactionStatus.SUCCESS;
                case RESOLVED_FAILED -> TransactionStatus.FAILED;
                default -> null;
            };
            if (targetStatus != null) {
                tx.transitionTo(
                        targetStatus,
                        now,
                        targetStatus == TransactionStatus.FAILED ? request.resolutionNotes().trim() : null,
                        savedRecord.getExternalReference());
                transactionRepository.save(tx);

                Map<String, Object> meta = Map.of(
                        "discrepancyId", savedRecord.getId().toString(),
                        "resolutionStatus", request.resolutionStatus().name(),
                        "notes", savedRecord.getResolutionNotes());
                transactionEventService.recordEvent(
                        tx,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        targetStatus,
                        correlationId,
                        actor,
                        "Reconciliation resolved to " + targetStatus,
                        meta,
                        now);
                transactionEventService.recordEvent(
                        tx,
                        EventType.RECONCILIATION_RESOLVED,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        targetStatus,
                        correlationId,
                        actor,
                        savedRecord.getResolutionNotes(),
                        meta,
                        now);
            }
        }

        auditLogService.record(
                actor,
                "RECONCILIATION_DISCREPANCY_RESOLVED",
                "ReconciliationRecord",
                savedRecord.getId(),
                correlationId,
                Map.of(
                        "discrepancyId", savedRecord.getId().toString(),
                        "transactionId", tx != null ? tx.getId().toString() : "ORPHAN",
                        "resolutionStatus", request.resolutionStatus().name(),
                        "notes", savedRecord.getResolutionNotes()),
                now);

        return ReconciliationDiscrepancyResponse.fromEntity(savedRecord);
    }

    private List<PaymentProvider> resolveTargetProviders(String providerCodeFilter) {
        if (providerCodeFilter != null) {
            PaymentProvider provider = paymentProviderRepository.findByCode(providerCodeFilter)
                    .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", providerCodeFilter));
            return List.of(provider);
        }
        return paymentProviderRepository.findAll();
    }

    private List<Transaction> fetchInternalTransactions(
            String providerCodeFilter, Instant windowStart, Instant windowEnd) {
        Specification<Transaction> spec = (root, query, cb) -> {
            if (query != null && !Long.class.equals(query.getResultType())) {
                root.fetch("paymentProvider", JoinType.INNER);
            }
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(root.get("status").in(RECONCILABLE_STATUSES));
            if (providerCodeFilter != null) {
                predicates.add(cb.equal(
                        cb.upper(root.join("paymentProvider", JoinType.INNER).get("code")),
                        providerCodeFilter.toUpperCase()));
            }
            if (windowStart != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), windowStart));
            }
            if (windowEnd != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), windowEnd));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return transactionRepository.findAll(spec, Sort.by(Sort.Direction.ASC, "createdAt"));
    }

    private ReconciliationRecord buildDiscrepancyRecord(
            Transaction tx,
            DiscrepancyType type,
            String providerCode,
            String externalRef,
            TransactionStatus expectedStatus,
            TransactionStatus providerStatus,
            BigDecimal expectedAmount,
            BigDecimal providerAmount,
            String expectedCurrency,
            String providerCurrency,
            String reason,
            Instant flaggedAt) {
        ReconciliationRecord rec = new ReconciliationRecord(
                tx,
                ReconciliationStatus.OPEN,
                expectedStatus,
                expectedAmount,
                reason,
                flaggedAt);
        rec.setDiscrepancyType(type);
        rec.setProviderCode(providerCode);
        rec.setExternalReference(externalRef);
        rec.setProviderReportedStatus(providerStatus);
        rec.setProviderReportedAmount(providerAmount);
        rec.setExpectedCurrency(expectedCurrency);
        rec.setProviderReportedCurrency(providerCurrency);
        return rec;
    }

    private void markTransactionForReconciliation(
            Transaction tx,
            DiscrepancyType type,
            String reason,
            String correlationId,
            Instant executedAt) {
        TransactionStatus previousStatus = tx.getStatus();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("discrepancyType", type.name());
        meta.put("previousStatus", previousStatus.name());
        meta.put("reason", reason);

        if (previousStatus != TransactionStatus.RECONCILIATION_REQUIRED
                && previousStatus.canTransitionTo(TransactionStatus.RECONCILIATION_REQUIRED)) {
            tx.transitionTo(TransactionStatus.RECONCILIATION_REQUIRED, executedAt, null, null);
            transactionRepository.save(tx);

            transactionEventService.recordEvent(
                    tx,
                    EventType.STATUS_CHANGED,
                    previousStatus,
                    TransactionStatus.RECONCILIATION_REQUIRED,
                    correlationId,
                    "RECONCILIATION_ENGINE",
                    "Marked RECONCILIATION_REQUIRED due to " + type,
                    meta,
                    executedAt);
        }

        transactionEventService.recordEvent(
                tx,
                EventType.RECONCILIATION_FLAGGED,
                previousStatus,
                tx.getStatus(),
                correlationId,
                "RECONCILIATION_ENGINE",
                reason,
                meta,
                executedAt);

        auditLogService.record(
                "RECONCILIATION_ENGINE",
                "RECONCILIATION_DISCREPANCY_FLAGGED",
                TransactionEventService.AGGREGATE_TYPE,
                tx.getId(),
                correlationId,
                meta,
                executedAt);
    }

    private String resolveCorrelationId() {
        String mdcId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return (mdcId != null && !mdcId.isBlank()) ? mdcId : UUID.randomUUID().toString();
    }
}
