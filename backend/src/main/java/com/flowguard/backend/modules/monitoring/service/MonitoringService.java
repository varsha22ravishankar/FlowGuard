package com.flowguard.backend.modules.monitoring.service;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.cache.config.FlowGuardCacheConfig;
import com.flowguard.backend.modules.monitoring.dto.AnomalyAlertResponse;
import com.flowguard.backend.modules.monitoring.dto.CreateAnomalyAlertRequest;
import com.flowguard.backend.modules.monitoring.dto.DashboardSummaryResponse;
import com.flowguard.backend.modules.monitoring.dto.DashboardSummaryResponse.TransactionTrendPoint;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import com.flowguard.backend.modules.monitoring.repository.AnomalyAlertRepository;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.service.ProviderManagementService;
import com.flowguard.backend.modules.reconciliation.repository.ReconciliationRecordRepository;
import com.flowguard.backend.modules.recovery.repository.DeadLetterEntryRepository;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MonitoringService {

    private static final DateTimeFormatter BUCKET_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:00").withZone(ZoneOffset.UTC);

    private final TransactionRepository transactionRepository;
    private final TransactionEventRepository transactionEventRepository;
    private final ReconciliationRecordRepository reconciliationRecordRepository;
    private final DeadLetterEntryRepository deadLetterEntryRepository;
    private final AnomalyAlertRepository anomalyAlertRepository;
    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderManagementService providerManagementService;
    private final AuditLogService auditLogService;
    private final TransactionMapper transactionMapper;
    private final Clock clock;

    public MonitoringService(
            TransactionRepository transactionRepository,
            TransactionEventRepository transactionEventRepository,
            ReconciliationRecordRepository reconciliationRecordRepository,
            DeadLetterEntryRepository deadLetterEntryRepository,
            AnomalyAlertRepository anomalyAlertRepository,
            PaymentProviderRepository paymentProviderRepository,
            ProviderManagementService providerManagementService,
            AuditLogService auditLogService,
            TransactionMapper transactionMapper,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
        this.reconciliationRecordRepository = reconciliationRecordRepository;
        this.deadLetterEntryRepository = deadLetterEntryRepository;
        this.anomalyAlertRepository = anomalyAlertRepository;
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerManagementService = providerManagementService;
        this.auditLogService = auditLogService;
        this.transactionMapper = transactionMapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE, key = "'summary'")
    public DashboardSummaryResponse getDashboardSummary() {
        List<Transaction> allTransactions = transactionRepository.findAll(Sort.by(Sort.Direction.ASC, "createdAt"));

        long total = allTransactions.size();
        long success = 0;
        long failed = 0;
        long pending = 0;
        long processing = 0;
        long reconRequired = 0;
        BigDecimal totalVolume = BigDecimal.ZERO;

        Map<String, TrendAccumulator> buckets = new TreeMap<>();

        for (Transaction tx : allTransactions) {
            totalVolume = totalVolume.add(tx.getAmount());
            String bucketKey = BUCKET_FORMAT.format(tx.getCreatedAt() != null ? tx.getCreatedAt() : Instant.now(clock));
            TrendAccumulator acc = buckets.computeIfAbsent(bucketKey, k -> new TrendAccumulator());
            acc.total++;
            acc.volume = acc.volume.add(tx.getAmount());

            switch (tx.getStatus()) {
                case SUCCESS -> {
                    success++;
                    acc.success++;
                }
                case FAILED -> {
                    failed++;
                    acc.failed++;
                }
                case PENDING -> {
                    pending++;
                    acc.pending++;
                }
                case PROCESSING -> processing++;
                case RECONCILIATION_REQUIRED -> {
                    reconRequired++;
                    acc.pending++;
                }
                case CREATED -> {
                    // counted in total
                }
            }
        }

        BigDecimal successRate = total > 0
                ? BigDecimal.valueOf(success * 100.0).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        long openDiscrepancies = reconciliationRecordRepository
                .findByStatusOrderByFlaggedAtAsc(ReconciliationStatus.OPEN).size();
        long openAlerts = anomalyAlertRepository.countByStatus(AnomalyAlertStatus.OPEN);
        long openDlq = deadLetterEntryRepository
                .findByStatusOrderByDeadLetteredAtDesc(DeadLetterStatus.OPEN).size();

        List<TransactionTrendPoint> trends = buckets.entrySet().stream()
                .map(e -> new TransactionTrendPoint(
                        e.getKey(),
                        e.getValue().total,
                        e.getValue().success,
                        e.getValue().failed,
                        e.getValue().pending,
                        e.getValue().volume))
                .toList();

        List<TransactionEventResponse> recentEvents = transactionEventRepository
                .findTop15ByOrderByOccurredAtDesc().stream()
                .map(transactionMapper::toEventResponse)
                .toList();

        List<AnomalyAlertResponse> recentAlerts = anomalyAlertRepository
                .findTop10ByOrderByDetectedAtDesc().stream()
                .map(AnomalyAlertResponse::fromEntity)
                .toList();

        return new DashboardSummaryResponse(
                total,
                success,
                failed,
                pending,
                processing,
                reconRequired,
                openDiscrepancies,
                openAlerts,
                openDlq,
                totalVolume,
                successRate,
                providerManagementService.getAllProvidersHealth(),
                trends,
                recentEvents,
                recentAlerts);
    }

    @Transactional(readOnly = true)
    public List<AnomalyAlertResponse> listAlerts(AnomalyAlertStatus status, AnomalySeverity severity) {
        Specification<AnomalyAlert> spec = (root, query, cb) -> {
            if (query != null && !Long.class.equals(query.getResultType())) {
                root.fetch("transaction", JoinType.LEFT);
                root.fetch("paymentProvider", JoinType.LEFT);
            }
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (severity != null) {
                predicates.add(cb.equal(root.get("severity"), severity));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return anomalyAlertRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "detectedAt")).stream()
                .map(AnomalyAlertResponse::fromEntity)
                .toList();
    }

    @Transactional
    @CacheEvict(cacheNames = FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE, allEntries = true)
    public AnomalyAlertResponse createAlert(CreateAnomalyAlertRequest request) {
        Transaction tx = null;
        if (request.transactionId() != null) {
            tx = transactionRepository.findById(request.transactionId())
                    .orElseThrow(() -> new ResourceNotFoundException("Transaction", request.transactionId()));
        }
        PaymentProvider provider = null;
        if (request.providerCode() != null && !request.providerCode().isBlank()) {
            provider = paymentProviderRepository.findByCode(request.providerCode().trim())
                    .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", request.providerCode()));
        }

        Instant now = Instant.now(clock);
        AnomalyAlert saved = anomalyAlertRepository.save(new AnomalyAlert(
                tx,
                provider,
                request.alertType().trim(),
                request.severity(),
                AnomalyAlertStatus.OPEN,
                request.anomalyScore(),
                request.summary().trim(),
                request.metadata(),
                now));

        auditLogService.record(
                "MONITORING_ENGINE",
                "ANOMALY_ALERT_CREATED",
                "AnomalyAlert",
                saved.getId(),
                resolveCorrelationId(),
                Map.of(
                        "alertType", saved.getAlertType(),
                        "severity", saved.getSeverity().name(),
                        "score", saved.getAnomalyScore().toPlainString()),
                now);

        return AnomalyAlertResponse.fromEntity(saved);
    }

    @Transactional
    @CacheEvict(cacheNames = FlowGuardCacheConfig.DASHBOARD_SUMMARY_CACHE, allEntries = true)
    public AnomalyAlertResponse updateAlertStatus(UUID alertId, AnomalyAlertStatus targetStatus, String actor) {
        AnomalyAlert alert = anomalyAlertRepository.findById(alertId)
                .orElseThrow(() -> new ResourceNotFoundException("AnomalyAlert", alertId));
        if (targetStatus == AnomalyAlertStatus.OPEN) {
            throw new BadRequestException("Cannot transition alert back to OPEN");
        }

        Instant now = Instant.now(clock);
        alert.setStatus(targetStatus);
        if (targetStatus == AnomalyAlertStatus.RESOLVED || targetStatus == AnomalyAlertStatus.FALSE_POSITIVE) {
            alert.setResolvedAt(now);
        }
        AnomalyAlert saved = anomalyAlertRepository.save(alert);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("alertId", saved.getId().toString());
        details.put("status", targetStatus.name());
        auditLogService.record(
                (actor != null && !actor.isBlank()) ? actor.trim() : "OPERATOR",
                "ANOMALY_ALERT_" + targetStatus.name(),
                "AnomalyAlert",
                saved.getId(),
                resolveCorrelationId(),
                details,
                now);

        return AnomalyAlertResponse.fromEntity(saved);
    }

    private String resolveCorrelationId() {
        String cid = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return (cid != null && !cid.isBlank()) ? cid : UUID.randomUUID().toString();
    }

    private static final class TrendAccumulator {
        long total = 0;
        long success = 0;
        long failed = 0;
        long pending = 0;
        BigDecimal volume = BigDecimal.ZERO;
    }
}
