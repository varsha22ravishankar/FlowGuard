package com.flowguard.backend.modules.transaction.service;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.AmbiguousTransactionStateException;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ProviderUnavailableException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.service.ProviderGatewayService;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.ProcessTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.dto.TransitionTransactionStatusRequest;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionSpecifications;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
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
 * Implements FlowGuard's core Transaction Management Engine:
 * validated creation, unique reference generation, filtered/paginated retrieval,
 * state-machine lifecycle enforcement, and append-only lifecycle event recording.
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
    private final TransactionEventRepository transactionEventRepository;
    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderGatewayService providerGatewayService;
    private final TransactionMapper transactionMapper;
    private final Clock clock;

    public TransactionServiceImpl(
            TransactionRepository transactionRepository,
            TransactionEventRepository transactionEventRepository,
            PaymentProviderRepository paymentProviderRepository,
            ProviderGatewayService providerGatewayService,
            TransactionMapper transactionMapper,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerGatewayService = providerGatewayService;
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

        TransactionEvent createdEvent = new TransactionEvent(
                saved,
                EventType.TRANSACTION_CREATED,
                null,
                TransactionStatus.CREATED,
                correlationId,
                "SYSTEM",
                "Transaction initialized for provider " + provider.getCode(),
                now);
        transactionEventRepository.save(createdEvent);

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

        TransactionEvent statusEvent = new TransactionEvent(
                saved,
                EventType.STATUS_CHANGED,
                previousStatus,
                saved.getStatus(),
                correlationId,
                actor,
                details,
                now);
        transactionEventRepository.save(statusEvent);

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

        // Transition CREATED (or verified FAILED) -> PROCESSING
        TransactionStatus statusBeforeDispatch = transaction.getStatus();
        transaction.transitionTo(TransactionStatus.PROCESSING, dispatchTime, null, null);
        transactionRepository.save(transaction);

        transactionEventRepository.save(new TransactionEvent(
                transaction,
                EventType.STATUS_CHANGED,
                statusBeforeDispatch,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Transitioned to PROCESSING for provider dispatch",
                dispatchTime));

        transactionEventRepository.save(new TransactionEvent(
                transaction,
                EventType.PROVIDER_DISPATCHED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Dispatched payment to " + provider.getCode() + " (scenario=" + scenario + ")",
                dispatchTime));

        ProviderResponse providerResponse = providerGatewayService.dispatchPayment(transaction, scenario);
        Instant responseTime = providerResponse.getReceivedAt() != null
                ? providerResponse.getReceivedAt()
                : Instant.now(clock);

        transactionEventRepository.save(new TransactionEvent(
                transaction,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "PROVIDER_GATEWAY",
                "Provider outcome=" + providerResponse.getOutcome()
                        + " code=" + providerResponse.getResponseCode()
                        + " latencyMs=" + providerResponse.getLatencyMs(),
                responseTime));

        applyDispatchOutcome(transaction, providerResponse, responseTime, correlationId);
        Transaction saved = transactionRepository.save(transaction);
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

        transactionEventRepository.save(new TransactionEvent(
                transaction,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                currentStatus,
                currentStatus,
                correlationId,
                "PROVIDER_VERIFIER",
                "Status verification outcome=" + verification.getOutcome()
                        + " code=" + verification.getResponseCode(),
                verifiedAt));

        ProviderOutcome outcome = verification.getOutcome();
        if (outcome == ProviderOutcome.SUCCESS) {
            transaction.transitionTo(
                    TransactionStatus.SUCCESS, verifiedAt, null, verification.getProviderReference());
            recordVerificationResolutionEvents(
                    transaction, currentStatus, TransactionStatus.SUCCESS, correlationId, verifiedAt,
                    "Verified settled with provider");
        } else if (outcome == ProviderOutcome.FAILURE) {
            transaction.transitionTo(
                    TransactionStatus.FAILED,
                    verifiedAt,
                    verification.getResponseMessage(),
                    verification.getProviderReference());
            recordVerificationResolutionEvents(
                    transaction, currentStatus, TransactionStatus.FAILED, correlationId, verifiedAt,
                    "Verified failed with provider; safe to retry");
        } else {
            // Outcome is still PENDING or TIMEOUT: remain safely in ambiguous state; never assume FAILED
            log.info(
                    "Transaction id={} remains in {} after provider status check returned {}",
                    transaction.getId(),
                    currentStatus,
                    outcome);
        }

        Transaction saved = transactionRepository.save(transaction);
        return transactionMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TransactionEventResponse> getTransactionEvents(UUID id) {
        if (!transactionRepository.existsById(id)) {
            throw new ResourceNotFoundException("Transaction", id);
        }
        return transactionEventRepository.findByTransactionIdOrderByOccurredAtAsc(id).stream()
                .map(transactionMapper::toEventResponse)
                .toList();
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
                transactionEventRepository.save(new TransactionEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.SUCCESS,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Payment confirmed settled by provider",
                        responseTime));
            }
            case FAILURE -> {
                transaction.transitionTo(
                        TransactionStatus.FAILED,
                        responseTime,
                        providerResponse.getResponseMessage(),
                        providerResponse.getProviderReference());
                transactionEventRepository.save(new TransactionEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.FAILED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Payment confirmed declined by provider: " + providerResponse.getResponseCode(),
                        responseTime));
            }
            case PENDING -> {
                transaction.transitionTo(
                        TransactionStatus.PENDING,
                        responseTime,
                        null,
                        providerResponse.getProviderReference());
                transactionEventRepository.save(new TransactionEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.PENDING,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Provider returned PENDING; outcome verification required before retry",
                        responseTime));
            }
            case TIMEOUT -> {
                // Never treat a timeout as proof of failure; flag for verification/reconciliation
                transaction.transitionTo(
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        responseTime,
                        null,
                        null);
                transactionEventRepository.save(new TransactionEvent(
                        transaction,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Provider timed out; outcome unknown — flagged for status verification",
                        responseTime));
                transactionEventRepository.save(new TransactionEvent(
                        transaction,
                        EventType.RECONCILIATION_FLAGGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "PROVIDER_GATEWAY",
                        "Timeout cannot be treated as failure; verify authoritative status before retrying",
                        responseTime));
            }
        }
    }

    private void recordVerificationResolutionEvents(
            Transaction transaction,
            TransactionStatus fromStatus,
            TransactionStatus toStatus,
            String correlationId,
            Instant verifiedAt,
            String details) {
        transactionEventRepository.save(new TransactionEvent(
                transaction,
                EventType.STATUS_CHANGED,
                fromStatus,
                toStatus,
                correlationId,
                "PROVIDER_VERIFIER",
                details,
                verifiedAt));
        if (fromStatus == TransactionStatus.RECONCILIATION_REQUIRED) {
            transactionEventRepository.save(new TransactionEvent(
                    transaction,
                    EventType.RECONCILIATION_RESOLVED,
                    fromStatus,
                    toStatus,
                    correlationId,
                    "PROVIDER_VERIFIER",
                    details,
                    verifiedAt));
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
