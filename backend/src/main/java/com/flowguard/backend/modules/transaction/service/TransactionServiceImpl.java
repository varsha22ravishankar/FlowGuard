package com.flowguard.backend.modules.transaction.service;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.AmbiguousTransactionStateException;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ProviderUnavailableException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.monitoring.dto.AuditLogResponse;
import com.flowguard.backend.modules.monitoring.dto.OutboxEventResponse;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.monitoring.service.OutboxService;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.service.ProviderGatewayService;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.dto.RetryAttemptResponse;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.ProcessTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.dto.TransactionHistoryResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.dto.TransitionTransactionStatusRequest;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionSpecifications;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implements FlowGuard's core Transaction Management Engine with consistent, atomic
 * event history, append-only audit logs, recovery retry tracking, and transactional
 * outbox enqueuing on every state transition.
 */
@Service
public class TransactionServiceImpl implements TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionServiceImpl.class);
    private static final DateTimeFormatter REF_DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("createdAt", "updatedAt", "amount", "status", "referenceCode");
    private static final int MAX_PAGE_SIZE = 100;

    private final TransactionRepository transactionRepository;
    private final TransactionEventService transactionEventService;
    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderGatewayService providerGatewayService;
    private final RetryAttemptRepository retryAttemptRepository;
    private final AuditLogService auditLogService;
    private final OutboxService outboxService;
    private final TransactionMapper transactionMapper;
    private final Clock clock;

    public TransactionServiceImpl(
            TransactionRepository transactionRepository,
            TransactionEventService transactionEventService,
            PaymentProviderRepository paymentProviderRepository,
            ProviderGatewayService providerGatewayService,
            RetryAttemptRepository retryAttemptRepository,
            AuditLogService auditLogService,
            OutboxService outboxService,
            TransactionMapper transactionMapper,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.transactionEventService = transactionEventService;
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerGatewayService = providerGatewayService;
        this.retryAttemptRepository = retryAttemptRepository;
        this.auditLogService = auditLogService;
        this.outboxService = outboxService;
        this.transactionMapper = transactionMapper;
        this.clock = clock;
    }

    @Override
    @Transactional
    public TransactionResponse createTransaction(CreateTransactionRequest request, String idempotencyKey) {
        String providerCode = request.providerCode().trim();
        PaymentProvider provider = paymentProviderRepository.findByCode(providerCode)
                .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", providerCode));

        if (!provider.isActive() || provider.getStatus() == ProviderStatus.DISABLED) {
            throw new ProviderUnavailableException(provider.getCode());
        }

        Instant now = Instant.now(clock);
        String correlationId = resolveCorrelationId();
        String normalizedIdempotencyKey = (idempotencyKey != null && !idempotencyKey.isBlank())
                ? idempotencyKey.trim()
                : null;
        String referenceCode = generateUniqueReferenceCode(now);

        Transaction transaction = new Transaction(
                referenceCode,
                normalizedIdempotencyKey,
                provider,
                null,
                request.payerIdentifier().trim(),
                request.payeeIdentifier().trim(),
                request.amount(),
                request.currency().trim().toUpperCase(Locale.ROOT),
                TransactionStatus.CREATED,
                correlationId);
        transaction.setMetadata(transactionMapper.serializeMetadata(request.metadata()));

        Transaction saved = transactionRepository.save(transaction);

        Map<String, Object> eventMeta = new LinkedHashMap<>();
        eventMeta.put("referenceCode", saved.getReferenceCode());
        eventMeta.put("providerCode", provider.getCode());
        eventMeta.put("amount", saved.getAmount().toPlainString());
        eventMeta.put("currency", saved.getCurrency());
        if (normalizedIdempotencyKey != null) {
            eventMeta.put("idempotencyKey", normalizedIdempotencyKey);
        }

        transactionEventService.recordEvent(
                saved,
                EventType.TRANSACTION_CREATED,
                null,
                TransactionStatus.CREATED,
                correlationId,
                "SYSTEM",
                "Transaction initialized for provider " + provider.getCode(),
                eventMeta,
                now);

        auditLogService.record(
                "SYSTEM",
                "TRANSACTION_CREATED",
                TransactionEventService.AGGREGATE_TYPE,
                saved.getId(),
                correlationId,
                eventMeta,
                now);

        log.info(
                "Created transaction id={} ref={} provider={} amount={} {}",
                saved.getId(),
                saved.getReferenceCode(),
                provider.getCode(),
                saved.getAmount(),
                saved.getCurrency());

        return transactionMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionResponse getTransactionById(UUID id) {
        Transaction transaction = transactionRepository.findWithProviderById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));
        return transactionMapper.toResponse(transaction);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionResponse getTransactionByReferenceCode(String referenceCode) {
        Transaction transaction = transactionRepository.findWithProviderByReferenceCode(referenceCode.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", referenceCode));
        return transactionMapper.toResponse(transaction);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<TransactionResponse> listTransactions(
            TransactionFilterCriteria criteria, Pageable pageable) {
        validateFilterCriteria(criteria);
        Pageable sanitizedPageable = sanitizePageable(pageable);

        Page<TransactionResponse> page = transactionRepository
                .findAll(TransactionSpecifications.fromCriteria(criteria), sanitizedPageable)
                .map(transactionMapper::toResponse);

        return PagedResponse.from(page);
    }

    @Override
    @Transactional
    public TransactionResponse transitionStatus(UUID id, TransitionTransactionStatusRequest request) {
        Transaction transaction = transactionRepository.findWithProviderById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        TransactionStatus previousStatus = transaction.getStatus();
        Instant now = Instant.now(clock);

        transaction.transitionTo(
                request.targetStatus(),
                now,
                request.failureReason(),
                request.providerTransactionRef());

        Transaction saved = transactionRepository.save(transaction);

        String actor = (request.actor() != null && !request.actor().isBlank())
                ? request.actor().trim()
                : "SYSTEM";
        String correlationId = resolveCorrelationId();
        String details = buildTransitionDetails(request);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("fromStatus", previousStatus.name());
        meta.put("toStatus", saved.getStatus().name());
        if (request.providerTransactionRef() != null && !request.providerTransactionRef().isBlank()) {
            meta.put("providerTransactionRef", request.providerTransactionRef());
        }
        if (request.failureReason() != null && !request.failureReason().isBlank()) {
            meta.put("failureReason", request.failureReason());
        }

        transactionEventService.recordEvent(
                saved,
                EventType.STATUS_CHANGED,
                previousStatus,
                saved.getStatus(),
                correlationId,
                actor,
                details,
                meta,
                now);

        auditLogService.record(
                actor,
                "TRANSACTION_STATUS_TRANSITIONED",
                TransactionEventService.AGGREGATE_TYPE,
                saved.getId(),
                correlationId,
                meta,
                now);

        log.info(
                "Transitioned transaction id={} ref={} from {} to {}",
                saved.getId(),
                saved.getReferenceCode(),
                previousStatus,
                saved.getStatus());

        return transactionMapper.toResponse(saved);
    }

    @Override
    @Transactional
    public TransactionResponse processTransaction(UUID id, ProcessTransactionRequest request) {
        Transaction transaction = transactionRepository.findWithProviderById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        // Safety invariant: never re-dispatch or retry an ambiguous transaction before verifying outcome
        if (transaction.getStatus() == TransactionStatus.PENDING
                || transaction.getStatus() == TransactionStatus.RECONCILIATION_REQUIRED) {
            throw new AmbiguousTransactionStateException(id, transaction.getStatus());
        }

        PaymentProvider provider = transaction.getPaymentProvider();
        if (!provider.isActive() || provider.getStatus() == ProviderStatus.DISABLED) {
            throw new ProviderUnavailableException(provider.getCode());
        }

        SimulationScenario scenario = resolveSimulationScenario(request, transaction);
        Instant dispatchTime = Instant.now(clock);
        String correlationId = resolveCorrelationId();

        TransactionStatus statusBeforeDispatch = transaction.getStatus();
        boolean isRetry = statusBeforeDispatch == TransactionStatus.FAILED;

        transaction.transitionTo(TransactionStatus.PROCESSING, dispatchTime, null, null);
        transactionRepository.save(transaction);

        RetryAttempt retryAttempt = null;
        if (isRetry) {
            retryAttempt = new RetryAttempt(
                    transaction,
                    transaction.getRetryCount(),
                    RetryStatus.IN_PROGRESS,
                    0L,
                    dispatchTime);
            retryAttempt.setExecutedAt(dispatchTime);
            retryAttempt = retryAttemptRepository.save(retryAttempt);

            transactionEventService.recordEvent(
                    transaction,
                    EventType.RETRY_EXECUTED,
                    statusBeforeDispatch,
                    TransactionStatus.PROCESSING,
                    correlationId,
                    "RECOVERY_ENGINE",
                    "Executing verified recovery retry attempt #" + retryAttempt.getAttemptNumber(),
                    Map.of(
                            "attemptNumber", retryAttempt.getAttemptNumber(),
                            "retryAttemptId", retryAttempt.getId().toString(),
                            "providerCode", provider.getCode()),
                    dispatchTime);
        }

        transactionEventService.recordEvent(
                transaction,
                EventType.STATUS_CHANGED,
                statusBeforeDispatch,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Transitioned to PROCESSING for provider dispatch",
                Map.of("providerCode", provider.getCode(), "isRetry", isRetry),
                dispatchTime);

        transactionEventService.recordEvent(
                transaction,
                EventType.PROVIDER_DISPATCHED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Dispatched payment to " + provider.getCode() + " (scenario=" + scenario + ")",
                Map.of("providerCode", provider.getCode(), "scenario", scenario.name()),
                dispatchTime);

        ProviderResponse providerResponse =
                providerGatewayService.dispatchPayment(transaction, scenario, retryAttempt);
        Instant responseTime = providerResponse.getReceivedAt() != null
                ? providerResponse.getReceivedAt()
                : Instant.now(clock);

        Map<String, Object> responseMeta = new LinkedHashMap<>();
        responseMeta.put("providerCode", provider.getCode());
        responseMeta.put("outcome", providerResponse.getOutcome().name());
        responseMeta.put("httpStatusCode", providerResponse.getHttpStatusCode());
        responseMeta.put("responseCode", providerResponse.getResponseCode());
        responseMeta.put("latencyMs", providerResponse.getLatencyMs());
        if (providerResponse.getProviderReference() != null) {
            responseMeta.put("providerReference", providerResponse.getProviderReference());
        }

        transactionEventService.recordEvent(
                transaction,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Provider outcome=" + providerResponse.getOutcome()
                        + " code=" + providerResponse.getResponseCode()
                        + " latencyMs=" + providerResponse.getLatencyMs(),
                responseMeta,
                responseTime);

        applyDispatchOutcome(transaction, providerResponse, retryAttempt, responseTime, correlationId);
        Transaction saved = transactionRepository.save(transaction);

        Map<String, Object> auditDetails = new LinkedHashMap<>(responseMeta);
        auditDetails.put("finalStatus", saved.getStatus().name());
        auditDetails.put("isRetry", isRetry);
        auditLogService.record(
                isRetry ? "RECOVERY_ENGINE" : "PROVIDER_GATEWAY",
                isRetry ? "TRANSACTION_RETRY_EXECUTED" : "TRANSACTION_PROCESSED",
                TransactionEventService.AGGREGATE_TYPE,
                saved.getId(),
                correlationId,
                auditDetails,
                responseTime);

        return transactionMapper.toResponse(saved);
    }

    @Override
    @Transactional
    public TransactionResponse verifyTransactionStatus(UUID id) {
        Transaction transaction = transactionRepository.findWithProviderById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        TransactionStatus currentStatus = transaction.getStatus();
        if (currentStatus != TransactionStatus.PENDING
                && currentStatus != TransactionStatus.RECONCILIATION_REQUIRED) {
            throw new BadRequestException(
                    "Provider status verification applies only to PENDING or RECONCILIATION_REQUIRED transactions; "
                            + "current status is " + currentStatus);
        }

        String correlationId = resolveCorrelationId();
        ProviderResponse verification = providerGatewayService.verifyTransactionStatus(transaction);
        Instant verifiedAt = verification.getReceivedAt() != null
                ? verification.getReceivedAt()
                : Instant.now(clock);

        Map<String, Object> verifyMeta = new LinkedHashMap<>();
        verifyMeta.put("outcome", verification.getOutcome().name());
        verifyMeta.put("responseCode", verification.getResponseCode());
        verifyMeta.put("latencyMs", verification.getLatencyMs());
        if (verification.getProviderReference() != null) {
            verifyMeta.put("providerReference", verification.getProviderReference());
        }

        transactionEventService.recordEvent(
                transaction,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                currentStatus,
                currentStatus,
                correlationId,
                "PROVIDER_VERIFIER",
                "Status verification outcome=" + verification.getOutcome()
                        + " code=" + verification.getResponseCode(),
                verifyMeta,
                verifiedAt);

        ProviderOutcome outcome = verification.getOutcome();
        if (outcome == ProviderOutcome.SUCCESS) {
            transaction.transitionTo(
                    TransactionStatus.SUCCESS, verifiedAt, null, verification.getProviderReference());
            recordVerificationResolutionEvents(
                    transaction, currentStatus, TransactionStatus.SUCCESS, correlationId, verifiedAt,
                    "Verified settled with provider", verifyMeta);
        } else if (outcome == ProviderOutcome.FAILURE) {
            transaction.transitionTo(
                    TransactionStatus.FAILED,
                    verifiedAt,
                    verification.getResponseMessage(),
                    verification.getProviderReference());
            recordVerificationResolutionEvents(
                    transaction, currentStatus, TransactionStatus.FAILED, correlationId, verifiedAt,
                    "Verified failed with provider; safe to retry", verifyMeta);
        } else {
            log.info(
                    "Transaction id={} remains in {} after provider status check returned {}",
                    transaction.getId(),
                    currentStatus,
                    outcome);
        }

        Transaction saved = transactionRepository.save(transaction);

        verifyMeta.put("previousStatus", currentStatus.name());
        verifyMeta.put("resolvedStatus", saved.getStatus().name());
        auditLogService.record(
                "PROVIDER_VERIFIER",
                "TRANSACTION_STATUS_VERIFIED",
                TransactionEventService.AGGREGATE_TYPE,
                saved.getId(),
                correlationId,
                verifyMeta,
                verifiedAt);

        return transactionMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransactionEventResponse> getTransactionEvents(UUID id, EventType eventType) {
        if (!transactionRepository.existsById(id)) {
            throw new ResourceNotFoundException("Transaction", id);
        }
        return transactionEventService.getEventsForTransaction(id, eventType);
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionHistoryResponse getTransactionHistory(UUID id) {
        Transaction transaction = transactionRepository.findWithProviderById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        TransactionResponse txDto = transactionMapper.toResponse(transaction);
        List<TransactionEventResponse> events = transactionEventService.getEventsForTransaction(id, null);
        List<ProviderResponseDto> providerResponses = providerGatewayService.getRecordedResponses(id);
        List<RetryAttemptResponse> retryAttempts = retryAttemptRepository
                .findByTransactionIdOrderByAttemptNumberAsc(id).stream()
                .map(RetryAttemptResponse::fromEntity)
                .toList();
        List<AuditLogResponse> auditLogs = auditLogService.getAuditHistoryForEntity(
                TransactionEventService.AGGREGATE_TYPE, id);

        return new TransactionHistoryResponse(txDto, events, providerResponses, retryAttempts, auditLogs);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditLogResponse> getTransactionAuditLogs(UUID id) {
        if (!transactionRepository.existsById(id)) {
            throw new ResourceNotFoundException("Transaction", id);
        }
        return auditLogService.getAuditHistoryForEntity(TransactionEventService.AGGREGATE_TYPE, id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OutboxEventResponse> getTransactionOutboxEvents(UUID id) {
        if (!transactionRepository.existsById(id)) {
            throw new ResourceNotFoundException("Transaction", id);
        }
        return outboxService.getEventsForAggregate(TransactionEventService.AGGREGATE_TYPE, id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProviderResponseDto> getProviderResponses(UUID id) {
        if (!transactionRepository.existsById(id)) {
            throw new ResourceNotFoundException("Transaction", id);
        }
        return providerGatewayService.getRecordedResponses(id);
    }

    private void applyDispatchOutcome(
            Transaction transaction,
            ProviderResponse providerResponse,
            RetryAttempt retryAttempt,
            Instant responseTime,
            String correlationId) {
        ProviderOutcome outcome = providerResponse.getOutcome();
        switch (outcome) {
            case SUCCESS -> {
                transaction.transitionTo(
                        TransactionStatus.SUCCESS,
                        responseTime,
                        null,
                        providerResponse.getProviderReference());
                if (retryAttempt != null) {
                    retryAttempt.setStatus(RetryStatus.SUCCEEDED);
                    retryAttempt.setCompletedAt(responseTime);
                    retryAttemptRepository.save(retryAttempt);
                }
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("outcome", outcome.name());
                if (providerResponse.getProviderReference() != null) {
                    meta.put("providerReference", providerResponse.getProviderReference());
                }
                transactionEventService.recordEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.SUCCESS,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Payment confirmed settled by provider",
                        meta,
                        responseTime);
            }
            case FAILURE -> {
                transaction.transitionTo(
                        TransactionStatus.FAILED,
                        responseTime,
                        providerResponse.getResponseMessage(),
                        providerResponse.getProviderReference());
                if (retryAttempt != null) {
                    retryAttempt.setStatus(RetryStatus.FAILED);
                    retryAttempt.setCompletedAt(responseTime);
                    retryAttempt.setErrorCode(providerResponse.getResponseCode());
                    retryAttempt.setErrorMessage(providerResponse.getResponseMessage());
                    retryAttemptRepository.save(retryAttempt);
                }
                transactionEventService.recordEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.FAILED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Payment confirmed declined by provider: " + providerResponse.getResponseCode(),
                        Map.of(
                                "outcome", outcome.name(),
                                "responseCode", String.valueOf(providerResponse.getResponseCode())),
                        responseTime);
            }
            case PENDING -> {
                transaction.transitionTo(
                        TransactionStatus.PENDING,
                        responseTime,
                        null,
                        providerResponse.getProviderReference());
                transactionEventService.recordEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.PENDING,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Provider returned PENDING; outcome verification required before retry",
                        Map.of("outcome", outcome.name()),
                        responseTime);
            }
            case TIMEOUT -> {
                transaction.transitionTo(
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        responseTime,
                        null,
                        null);
                Map<String, Object> timeoutMeta = Map.of(
                        "outcome", outcome.name(),
                        "responseCode", String.valueOf(providerResponse.getResponseCode()));
                transactionEventService.recordEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Provider timed out; outcome unknown — flagged for status verification",
                        timeoutMeta,
                        responseTime);
                transactionEventService.recordEvent(
                        transaction,
                        EventType.RECONCILIATION_FLAGGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Timeout cannot be treated as failure; verify authoritative status before retrying",
                        timeoutMeta,
                        responseTime);
            }
        }
    }

    private void recordVerificationResolutionEvents(
            Transaction transaction,
            TransactionStatus fromStatus,
            TransactionStatus toStatus,
            String correlationId,
            Instant verifiedAt,
            String details,
            Map<String, Object> meta) {
        transactionEventService.recordEvent(
                transaction,
                EventType.STATUS_CHANGED,
                fromStatus,
                toStatus,
                correlationId,
                "PROVIDER_VERIFIER",
                details,
                meta,
                verifiedAt);
        if (fromStatus == TransactionStatus.RECONCILIATION_REQUIRED) {
            transactionEventService.recordEvent(
                    transaction,
                    EventType.RECONCILIATION_RESOLVED,
                    fromStatus,
                    toStatus,
                    correlationId,
                    "PROVIDER_VERIFIER",
                    details,
                    meta,
                    verifiedAt);
        }
    }

    private SimulationScenario resolveSimulationScenario(
            ProcessTransactionRequest request, Transaction transaction) {
        if (request != null && request.simulationScenario() != null) {
            return request.simulationScenario();
        }
        Map<String, Object> metadata = transactionMapper.deserializeMetadata(transaction.getMetadata());
        if (metadata != null && metadata.get("simulationScenario") instanceof String rawScenario
                && !rawScenario.isBlank()) {
            try {
                return SimulationScenario.parseOrAuto(rawScenario);
            } catch (IllegalArgumentException ex) {
                throw new BadRequestException("Unsupported simulationScenario in metadata: " + rawScenario);
            }
        }
        return SimulationScenario.AUTO;
    }

    private String generateUniqueReferenceCode(Instant now) {
        String datePart = REF_DATE_FORMAT.format(now);
        String randomPart = UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        return "FG-TXN-" + datePart + "-" + randomPart;
    }

    private String resolveCorrelationId() {
        String mdcId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return (mdcId != null && !mdcId.isBlank()) ? mdcId : UUID.randomUUID().toString();
    }

    private void validateFilterCriteria(TransactionFilterCriteria criteria) {
        if (criteria == null) {
            return;
        }
        if (criteria.minAmount() != null && criteria.maxAmount() != null
                && criteria.minAmount().compareTo(criteria.maxAmount()) > 0) {
            throw new BadRequestException("minAmount cannot be greater than maxAmount");
        }
        if (criteria.createdFrom() != null && criteria.createdTo() != null
                && criteria.createdFrom().isAfter(criteria.createdTo())) {
            throw new BadRequestException("createdFrom cannot be after createdTo");
        }
    }

    private Pageable sanitizePageable(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            return PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));
        }

        int page = Math.max(0, pageable.getPageNumber());
        int size = Math.min(Math.max(1, pageable.getPageSize()), MAX_PAGE_SIZE);

        Sort sort = pageable.getSort();
        if (sort.isUnsorted()) {
            sort = Sort.by(Sort.Direction.DESC, "createdAt");
        } else {
            for (Sort.Order order : sort) {
                if (!ALLOWED_SORT_FIELDS.contains(order.getProperty())) {
                    throw new BadRequestException(
                            "Unsupported sort field '" + order.getProperty()
                                    + "'. Allowed fields: " + ALLOWED_SORT_FIELDS);
                }
            }
        }
        return PageRequest.of(page, size, sort);
    }

    private String buildTransitionDetails(TransitionTransactionStatusRequest request) {
        if (request.notes() != null && !request.notes().isBlank()) {
            return request.notes().trim();
        }
        if (request.failureReason() != null && !request.failureReason().isBlank()) {
            return request.failureReason().trim();
        }
        return "Lifecycle transition to " + request.targetStatus();
    }
}
