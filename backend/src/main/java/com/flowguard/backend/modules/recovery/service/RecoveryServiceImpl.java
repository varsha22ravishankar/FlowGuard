package com.flowguard.backend.modules.recovery.service;

import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker.CircuitBreakerSnapshot;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.dto.DeadLetterResponse;
import com.flowguard.backend.modules.recovery.dto.EligibleRecoveryOverview;
import com.flowguard.backend.modules.recovery.dto.RecoveryActionResult;
import com.flowguard.backend.modules.recovery.dto.RecoveryCycleSummary;
import com.flowguard.backend.modules.recovery.dto.ResolveDeadLetterRequest;
import com.flowguard.backend.modules.recovery.dto.RetryAttemptResponse;
import com.flowguard.backend.modules.recovery.entity.DeadLetterEntry;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.recovery.policy.ExponentialBackoffPolicy;
import com.flowguard.backend.modules.recovery.repository.DeadLetterEntryRepository;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.service.TransactionEventService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates eligibility discovery, safe uncertain-transaction verification,
 * scheduled exponential-backoff retry execution, Dead Letter Queue operations,
 * and circuit-breaker inspection.
 */
@Service
public class RecoveryServiceImpl implements RecoveryService {

    private final TransactionRepository transactionRepository;
    private final RetryAttemptRepository retryAttemptRepository;
    private final DeadLetterEntryRepository deadLetterEntryRepository;
    private final RecoveryExecutionWorker executionWorker;
    private final ProviderCircuitBreaker circuitBreaker;
    private final ExponentialBackoffPolicy backoffPolicy;
    private final AuditLogService auditLogService;
    private final TransactionMapper transactionMapper;
    private final Clock clock;

    public RecoveryServiceImpl(
            TransactionRepository transactionRepository,
            RetryAttemptRepository retryAttemptRepository,
            DeadLetterEntryRepository deadLetterEntryRepository,
            RecoveryExecutionWorker executionWorker,
            ProviderCircuitBreaker circuitBreaker,
            ExponentialBackoffPolicy backoffPolicy,
            AuditLogService auditLogService,
            TransactionMapper transactionMapper,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.retryAttemptRepository = retryAttemptRepository;
        this.deadLetterEntryRepository = deadLetterEntryRepository;
        this.executionWorker = executionWorker;
        this.circuitBreaker = circuitBreaker;
        this.backoffPolicy = backoffPolicy;
        this.auditLogService = auditLogService;
        this.transactionMapper = transactionMapper;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public EligibleRecoveryOverview getEligibleTransactions() {
        List<Transaction> failedTxs = transactionRepository
                .findByStatusInOrderByCreatedAtAsc(List.of(TransactionStatus.FAILED));
        List<TransactionResponse> retryEligible = failedTxs.stream()
                .filter(tx -> !deadLetterEntryRepository.existsByTransactionId(tx.getId()))
                .filter(tx -> tx.getRetryCount()
                        < backoffPolicy.effectiveMaxRetries(tx.getPaymentProvider().getMaxRetryAttempts()))
                .map(transactionMapper::toResponse)
                .toList();

        List<TransactionResponse> uncertain = transactionRepository
                .findByStatusInOrderByCreatedAtAsc(
                        List.of(TransactionStatus.PENDING, TransactionStatus.RECONCILIATION_REQUIRED))
                .stream()
                .map(transactionMapper::toResponse)
                .toList();

        int openDlqCount = deadLetterEntryRepository
                .findByStatusOrderByDeadLetteredAtDesc(DeadLetterStatus.OPEN)
                .size();

        return new EligibleRecoveryOverview(retryEligible, uncertain, openDlqCount);
    }

    @Override
    public RecoveryActionResult scheduleRetry(UUID transactionId) {
        return executionWorker.scheduleRetry(transactionId);
    }

    @Override
    public RecoveryActionResult recoverTransaction(
            UUID transactionId, SimulationScenario scenarioOverride, boolean ignoreBackoffWindow) {
        return executionWorker.recoverTransaction(transactionId, scenarioOverride, ignoreBackoffWindow);
    }

    @Override
    public RecoveryCycleSummary runRecoveryCycle(SimulationScenario scenarioOverride) {
        Instant startedAt = Instant.now(clock);
        List<RecoveryActionResult> actions = new ArrayList<>();

        int uncertainChecked = 0;
        int uncertainResolved = 0;
        int retriesExecuted = 0;
        int retriesSucceeded = 0;
        int retriesDeferred = 0;
        int deadLettered = 0;

        // Phase 1: Always verify uncertain (PENDING / RECONCILIATION_REQUIRED) transactions first
        List<Transaction> uncertainTxs = transactionRepository.findByStatusInOrderByCreatedAtAsc(
                List.of(TransactionStatus.PENDING, TransactionStatus.RECONCILIATION_REQUIRED));
        for (Transaction tx : uncertainTxs) {
            uncertainChecked++;
            RecoveryActionResult result = executionWorker.recoverTransaction(tx.getId(), scenarioOverride, false);
            actions.add(result);
            if ("VERIFIED_SUCCESS".equals(result.outcome())
                    || "VERIFIED_FAILED_RETRY_SCHEDULED".equals(result.outcome())) {
                uncertainResolved++;
            } else if ("DEAD_LETTERED".equals(result.outcome())) {
                uncertainResolved++;
                deadLettered++;
            } else if (result.outcome().startsWith("DEFERRED_")) {
                retriesDeferred++;
            }
        }

        // Phase 2: Execute scheduled retries whose exponential-backoff window has elapsed
        List<RetryAttempt> dueRetries = retryAttemptRepository
                .findByStatusAndScheduledAtLessThanEqualOrderByScheduledAtAsc(
                        RetryStatus.SCHEDULED, Instant.now(clock));
        for (RetryAttempt due : dueRetries) {
            RecoveryActionResult result = executionWorker.recoverTransaction(
                    due.getTransaction().getId(), scenarioOverride, false);
            actions.add(result);
            switch (result.outcome()) {
                case "RETRY_SUCCEEDED" -> {
                    retriesExecuted++;
                    retriesSucceeded++;
                }
                case "RETRY_FAILED_RESCHEDULED",
                        "RETRY_PENDING_VERIFICATION_REQUIRED",
                        "RETRY_TIMEOUT_RECONCILIATION_REQUIRED" -> retriesExecuted++;
                case "DEAD_LETTERED" -> {
                    retriesExecuted++;
                    deadLettered++;
                }
                case "DEFERRED_CIRCUIT_OPEN", "DEFERRED_PROVIDER_OUTAGE" -> retriesDeferred++;
                default -> {
                    // NO_ACTION_REQUIRED / NOT_DUE_YET
                }
            }
        }

        return new RecoveryCycleSummary(
                startedAt,
                uncertainChecked,
                uncertainResolved,
                retriesExecuted,
                retriesSucceeded,
                retriesDeferred,
                deadLettered,
                actions);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RetryAttemptResponse> getRetryAttempts(UUID transactionId) {
        if (!transactionRepository.existsById(transactionId)) {
            throw new ResourceNotFoundException("Transaction", transactionId);
        }
        return retryAttemptRepository.findByTransactionIdOrderByAttemptNumberAsc(transactionId).stream()
                .map(RetryAttemptResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<DeadLetterResponse> listDeadLetterEntries(DeadLetterStatus statusFilter) {
        List<DeadLetterEntry> entries = (statusFilter != null)
                ? deadLetterEntryRepository.findByStatusOrderByDeadLetteredAtDesc(statusFilter)
                : deadLetterEntryRepository.findAllByOrderByDeadLetteredAtDesc();
        return entries.stream()
                .map(DeadLetterResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional
    public DeadLetterResponse resolveDeadLetterEntry(UUID dlqId, ResolveDeadLetterRequest request) {
        DeadLetterEntry entry = deadLetterEntryRepository.findById(dlqId)
                .orElseThrow(() -> new ResourceNotFoundException("DeadLetterEntry", dlqId));
        if (entry.getStatus() == DeadLetterStatus.RESOLVED) {
            throw new BadRequestException("Dead letter entry " + dlqId + " is already RESOLVED");
        }

        Instant now = Instant.now(clock);
        entry.setStatus(DeadLetterStatus.RESOLVED);
        entry.setResolvedAt(now);
        entry.setResolutionNotes(request.resolutionNotes().trim());
        DeadLetterEntry saved = deadLetterEntryRepository.save(entry);

        String actor = (request.actor() != null && !request.actor().isBlank())
                ? request.actor().trim()
                : "OPERATOR";
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }

        auditLogService.record(
                actor,
                "DEAD_LETTER_RESOLVED",
                TransactionEventService.AGGREGATE_TYPE,
                saved.getTransaction().getId(),
                correlationId,
                Map.of(
                        "deadLetterId", saved.getId().toString(),
                        "resolutionNotes", saved.getResolutionNotes()),
                now);

        return DeadLetterResponse.fromEntity(saved);
    }

    @Override
    public List<CircuitBreakerSnapshot> getCircuitBreakers() {
        return circuitBreaker.getAllSnapshots();
    }

    @Override
    public CircuitBreakerSnapshot resetCircuitBreaker(String providerCode) {
        return circuitBreaker.reset(providerCode.trim());
    }
}
