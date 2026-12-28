package com.flowguard.backend.modules.recovery.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.AmbiguousTransactionStateException;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.cache.config.FlowGuardRedisProperties;
import com.flowguard.backend.modules.cache.lock.RecoveryCoordinationLock;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker.CircuitBreakerSnapshot;
import com.flowguard.backend.modules.provider.service.ProviderGatewayService;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.dto.RecoveryActionResult;
import com.flowguard.backend.modules.recovery.entity.DeadLetterEntry;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.recovery.policy.ExponentialBackoffPolicy;
import com.flowguard.backend.modules.recovery.repository.DeadLetterEntryRepository;
import com.flowguard.backend.modules.recovery.repository.RetryAttemptRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.service.TransactionEventService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Isolated per-transaction recovery worker.
 *
 * <p>Every method executes in its own {@link Propagation#REQUIRES_NEW} transaction and
 * acquires a {@code PESSIMISTIC_WRITE} ({@code SELECT ... FOR UPDATE}) row lock on the
 * target {@link Transaction}. This guarantees that concurrent schedulers or operator
 * recovery triggers can never process, verify, or retry the same transaction twice.</p>
 */
@Component
public class RecoveryExecutionWorker {

    private static final Logger log = LoggerFactory.getLogger(RecoveryExecutionWorker.class);
    private static final List<RetryStatus> ACTIVE_RETRY_STATUSES =
            List.of(RetryStatus.SCHEDULED, RetryStatus.IN_PROGRESS);

    private final TransactionRepository transactionRepository;
    private final RetryAttemptRepository retryAttemptRepository;
    private final DeadLetterEntryRepository deadLetterEntryRepository;
    private final ProviderGatewayService providerGatewayService;
    private final ProviderCircuitBreaker circuitBreaker;
    private final ExponentialBackoffPolicy backoffPolicy;
    private final TransactionEventService transactionEventService;
    private final AuditLogService auditLogService;
    private final RecoveryCoordinationLock recoveryCoordinationLock;
    private final FlowGuardRedisProperties redisProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RecoveryExecutionWorker(
            TransactionRepository transactionRepository,
            RetryAttemptRepository retryAttemptRepository,
            DeadLetterEntryRepository deadLetterEntryRepository,
            ProviderGatewayService providerGatewayService,
            ProviderCircuitBreaker circuitBreaker,
            ExponentialBackoffPolicy backoffPolicy,
            TransactionEventService transactionEventService,
            AuditLogService auditLogService,
            RecoveryCoordinationLock recoveryCoordinationLock,
            FlowGuardRedisProperties redisProperties,
            ObjectMapper objectMapper,
            Clock clock) {
        this.transactionRepository = transactionRepository;
        this.retryAttemptRepository = retryAttemptRepository;
        this.deadLetterEntryRepository = deadLetterEntryRepository;
        this.providerGatewayService = providerGatewayService;
        this.circuitBreaker = circuitBreaker;
        this.backoffPolicy = backoffPolicy;
        this.transactionEventService = transactionEventService;
        this.auditLogService = auditLogService;
        this.recoveryCoordinationLock = recoveryCoordinationLock;
        this.redisProperties = redisProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RecoveryActionResult scheduleRetry(UUID transactionId) {
        Transaction tx = transactionRepository.findByIdForUpdate(transactionId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", transactionId));

        if (isUncertainStatus(tx.getStatus())) {
            throw new AmbiguousTransactionStateException(transactionId, tx.getStatus());
        }
        if (tx.getStatus() != TransactionStatus.FAILED) {
            throw new BadRequestException(
                    "Only FAILED transactions can be scheduled for retry; current status is " + tx.getStatus());
        }

        Optional<DeadLetterEntry> existingDlq = deadLetterEntryRepository.findByTransactionId(transactionId);
        if (existingDlq.isPresent()) {
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "ALREADY_DEAD_LETTERED",
                    tx.getStatus(),
                    null,
                    null,
                    null,
                    existingDlq.get().getId(),
                    "Transaction is already in the Dead Letter Queue");
        }

        Optional<RetryAttempt> existingActive = retryAttemptRepository
                .findFirstByTransactionIdAndStatusInOrderByAttemptNumberDesc(transactionId, ACTIVE_RETRY_STATUSES);
        if (existingActive.isPresent()) {
            RetryAttempt active = existingActive.get();
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "ALREADY_SCHEDULED",
                    tx.getStatus(),
                    active.getAttemptNumber(),
                    active.getBackoffDelayMs(),
                    active.getScheduledAt(),
                    null,
                    "Retry attempt #" + active.getAttemptNumber() + " is already " + active.getStatus());
        }

        Instant now = Instant.now(clock);
        String correlationId = resolveCorrelationId();
        return scheduleNextOrDeadLetter(tx, now, correlationId, "RETRY_LIMIT_REACHED", tx.getFailureReason());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RecoveryActionResult recoverTransaction(
            UUID transactionId, SimulationScenario scenarioOverride, boolean ignoreBackoffWindow) {
        // Temporary distributed coordination lease (Redis SET NX PX) reduces cross-instance
        // lock contention; PostgreSQL PESSIMISTIC_WRITE below remains the authoritative guard.
        Duration leaseTtl = Duration.ofSeconds(redisProperties.getRecoveryLockTtlSeconds());
        Optional<String> lockToken = recoveryCoordinationLock.tryAcquire(transactionId, leaseTtl);
        if (lockToken.isEmpty()) {
            log.info("Skipping recovery for txId={} — temporary coordination lease held by peer worker", transactionId);
            return new RecoveryActionResult(
                    transactionId,
                    null,
                    "DEFERRED_LOCKED_BY_PEER",
                    null,
                    null,
                    null,
                    null,
                    null,
                    "Recovery coordination lease is currently held by another worker instance");
        }

        try {
            Transaction tx = transactionRepository.findByIdForUpdate(transactionId)
                    .orElseThrow(() -> new ResourceNotFoundException("Transaction", transactionId));

            Instant now = Instant.now(clock);
            String correlationId = resolveCorrelationId();

            if (isUncertainStatus(tx.getStatus())) {
                return verifyUncertainTransaction(tx, now, correlationId);
            }

            if (tx.getStatus() == TransactionStatus.FAILED) {
                return executeFailedTransactionRecovery(tx, scenarioOverride, ignoreBackoffWindow, now, correlationId);
            }

            // Terminal SUCCESS or CREATED/PROCESSING: safe idempotent no-op (prevents concurrent double execution)
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "NO_ACTION_REQUIRED",
                    tx.getStatus(),
                    null,
                    null,
                    null,
                    null,
                    "Transaction is in status " + tx.getStatus() + "; no recovery action needed");
        } finally {
            recoveryCoordinationLock.release(transactionId, lockToken.get());
        }
    }

    private RecoveryActionResult verifyUncertainTransaction(
            Transaction tx, Instant now, String correlationId) {
        PaymentProvider provider = tx.getPaymentProvider();

        // Check provider availability and circuit breaker before querying
        if (!provider.isActive() || provider.getStatus() == ProviderStatus.DISABLED) {
            auditLogService.record(
                    "RECOVERY_ENGINE",
                    "RECOVERY_DEFERRED_PROVIDER_OUTAGE",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    Map.of("providerCode", provider.getCode(), "status", tx.getStatus().name()),
                    now);
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "DEFERRED_PROVIDER_OUTAGE",
                    tx.getStatus(),
                    null,
                    null,
                    null,
                    null,
                    "Provider " + provider.getCode() + " is disabled/inactive; outcome verification deferred");
        }

        if (!circuitBreaker.isCallPermitted(provider.getCode())) {
            CircuitBreakerSnapshot snap = circuitBreaker.getSnapshot(provider.getCode());
            auditLogService.record(
                    "RECOVERY_ENGINE",
                    "RECOVERY_DEFERRED_CIRCUIT_OPEN",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    Map.of("providerCode", provider.getCode(), "openUntil", String.valueOf(snap.openUntil())),
                    now);
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "DEFERRED_CIRCUIT_OPEN",
                    tx.getStatus(),
                    null,
                    null,
                    snap.openUntil(),
                    null,
                    "Circuit breaker OPEN for provider " + provider.getCode() + "; verification deferred");
        }

        TransactionStatus previousStatus = tx.getStatus();
        ProviderResponse verification = providerGatewayService.verifyTransactionStatus(tx);
        Instant verifiedAt = verification.getReceivedAt() != null ? verification.getReceivedAt() : now;

        Map<String, Object> verifyMeta = new LinkedHashMap<>();
        verifyMeta.put("providerCode", provider.getCode());
        verifyMeta.put("outcome", verification.getOutcome().name());
        verifyMeta.put("responseCode", String.valueOf(verification.getResponseCode()));
        if (verification.getProviderReference() != null) {
            verifyMeta.put("providerReference", verification.getProviderReference());
        }

        transactionEventService.recordEvent(
                tx,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                previousStatus,
                previousStatus,
                correlationId,
                "RECOVERY_VERIFIER",
                "Recovery status verification outcome=" + verification.getOutcome(),
                verifyMeta,
                verifiedAt);

        if (verification.getOutcome() == ProviderOutcome.SUCCESS) {
            tx.transitionTo(TransactionStatus.SUCCESS, verifiedAt, null, verification.getProviderReference());
            transactionRepository.save(tx);

            recordResolutionEvents(tx, previousStatus, TransactionStatus.SUCCESS, correlationId, verifiedAt, verifyMeta);
            auditLogService.record(
                    "RECOVERY_VERIFIER",
                    "RECOVERY_VERIFICATION_RESOLVED_SUCCESS",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    verifyMeta,
                    verifiedAt);

            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "VERIFIED_SUCCESS",
                    TransactionStatus.SUCCESS,
                    null,
                    null,
                    null,
                    null,
                    "Provider confirmed payment settled; closed without retry to prevent duplicate charge");
        }

        if (verification.getOutcome() == ProviderOutcome.FAILURE) {
            tx.transitionTo(
                    TransactionStatus.FAILED,
                    verifiedAt,
                    verification.getResponseMessage(),
                    verification.getProviderReference());
            transactionRepository.save(tx);

            recordResolutionEvents(tx, previousStatus, TransactionStatus.FAILED, correlationId, verifiedAt, verifyMeta);
            auditLogService.record(
                    "RECOVERY_VERIFIER",
                    "RECOVERY_VERIFICATION_RESOLVED_FAILURE",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    verifyMeta,
                    verifiedAt);

            // Failure is now verified — safely schedule controlled retry or dead-letter if exhausted
            RecoveryActionResult scheduled = scheduleNextOrDeadLetter(
                    tx, verifiedAt, correlationId, verification.getResponseCode(), verification.getResponseMessage());
            String combinedOutcome = "DEAD_LETTERED".equals(scheduled.outcome())
                    ? "DEAD_LETTERED"
                    : "VERIFIED_FAILED_RETRY_SCHEDULED";
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    combinedOutcome,
                    tx.getStatus(),
                    scheduled.attemptNumber(),
                    scheduled.backoffDelayMs(),
                    scheduled.nextScheduledAt(),
                    scheduled.deadLetterId(),
                    "Provider confirmed failure; " + scheduled.details());
        }

        // Still PENDING or TIMEOUT: remain safely in uncertain state, NEVER blindly retry
        auditLogService.record(
                "RECOVERY_VERIFIER",
                "RECOVERY_VERIFICATION_STILL_UNCERTAIN",
                TransactionEventService.AGGREGATE_TYPE,
                tx.getId(),
                correlationId,
                verifyMeta,
                verifiedAt);
        return new RecoveryActionResult(
                tx.getId(),
                tx.getReferenceCode(),
                "STILL_UNCERTAIN",
                tx.getStatus(),
                null,
                null,
                null,
                null,
                "Provider outcome still " + verification.getOutcome() + "; retry blocked until verified");
    }

    private RecoveryActionResult executeFailedTransactionRecovery(
            Transaction tx,
            SimulationScenario scenarioOverride,
            boolean ignoreBackoffWindow,
            Instant now,
            String correlationId) {

        Optional<DeadLetterEntry> existingDlq = deadLetterEntryRepository.findByTransactionId(tx.getId());
        if (existingDlq.isPresent()) {
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "ALREADY_DEAD_LETTERED",
                    tx.getStatus(),
                    null,
                    null,
                    null,
                    existingDlq.get().getId(),
                    "Transaction already routed to Dead Letter Queue");
        }

        PaymentProvider provider = tx.getPaymentProvider();
        Optional<RetryAttempt> scheduledOpt = retryAttemptRepository
                .findFirstByTransactionIdAndStatusInOrderByAttemptNumberDesc(
                        tx.getId(), List.of(RetryStatus.SCHEDULED));

        // Guard 1: Provider disabled/inactive outage
        if (!provider.isActive() || provider.getStatus() == ProviderStatus.DISABLED) {
            Instant deferredUntil = now.plusMillis(backoffPolicy.computeDelayMs(1));
            scheduledOpt.ifPresent(attempt -> {
                attempt.setScheduledAt(deferredUntil);
                retryAttemptRepository.save(attempt);
            });
            auditLogService.record(
                    "RECOVERY_ENGINE",
                    "RECOVERY_DEFERRED_PROVIDER_OUTAGE",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    Map.of("providerCode", provider.getCode(), "deferredUntil", deferredUntil.toString()),
                    now);
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "DEFERRED_PROVIDER_OUTAGE",
                    tx.getStatus(),
                    scheduledOpt.map(RetryAttempt::getAttemptNumber).orElse(null),
                    null,
                    deferredUntil,
                    null,
                    "Provider " + provider.getCode() + " is disabled/inactive; retry deferred without burning attempt");
        }

        // Guard 2: Circuit breaker OPEN during provider outage
        if (!circuitBreaker.isCallPermitted(provider.getCode())) {
            CircuitBreakerSnapshot snap = circuitBreaker.getSnapshot(provider.getCode());
            Instant deferredUntil = snap.openUntil() != null
                    ? snap.openUntil()
                    : now.plusMillis(backoffPolicy.computeDelayMs(1));
            scheduledOpt.ifPresent(attempt -> {
                attempt.setScheduledAt(deferredUntil);
                retryAttemptRepository.save(attempt);
            });
            auditLogService.record(
                    "RECOVERY_ENGINE",
                    "RECOVERY_DEFERRED_CIRCUIT_OPEN",
                    TransactionEventService.AGGREGATE_TYPE,
                    tx.getId(),
                    correlationId,
                    Map.of(
                            "providerCode", provider.getCode(),
                            "consecutiveFailures", snap.consecutiveFailures(),
                            "openUntil", deferredUntil.toString()),
                    now);
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "DEFERRED_CIRCUIT_OPEN",
                    tx.getStatus(),
                    scheduledOpt.map(RetryAttempt::getAttemptNumber).orElse(null),
                    null,
                    deferredUntil,
                    null,
                    "Circuit breaker OPEN for provider " + provider.getCode() + "; retry deferred");
        }

        int effectiveMax = backoffPolicy.effectiveMaxRetries(provider.getMaxRetryAttempts());
        RetryAttempt attempt;
        if (scheduledOpt.isPresent()) {
            attempt = scheduledOpt.get();
            if (!ignoreBackoffWindow && attempt.getScheduledAt().isAfter(now)) {
                return new RecoveryActionResult(
                        tx.getId(),
                        tx.getReferenceCode(),
                        "NOT_DUE_YET",
                        tx.getStatus(),
                        attempt.getAttemptNumber(),
                        attempt.getBackoffDelayMs(),
                        attempt.getScheduledAt(),
                        null,
                        "Retry attempt #" + attempt.getAttemptNumber() + " scheduled for " + attempt.getScheduledAt());
            }
        } else {
            int nextAttemptNumber = retryAttemptRepository.findMaxAttemptNumberByTransactionId(tx.getId()) + 1;
            if (nextAttemptNumber > effectiveMax) {
                return routeToDeadLetter(
                        tx,
                        "MAX_RETRIES_EXCEEDED",
                        nextAttemptNumber - 1,
                        "RETRY_LIMIT_REACHED",
                        tx.getFailureReason(),
                        now,
                        correlationId);
            }
            long delayMs = backoffPolicy.computeDelayMs(nextAttemptNumber);
            attempt = retryAttemptRepository.save(new RetryAttempt(
                    tx, nextAttemptNumber, RetryStatus.SCHEDULED, delayMs, now));
        }

        // Execute controlled retry attempt
        tx.transitionTo(TransactionStatus.PROCESSING, now, null, null);
        transactionRepository.save(tx);

        attempt.setStatus(RetryStatus.IN_PROGRESS);
        attempt.setExecutedAt(now);
        retryAttemptRepository.save(attempt);

        SimulationScenario scenario = scenarioOverride != null ? scenarioOverride : SimulationScenario.AUTO;

        transactionEventService.recordEvent(
                tx,
                EventType.RETRY_EXECUTED,
                TransactionStatus.FAILED,
                TransactionStatus.PROCESSING,
                correlationId,
                "RECOVERY_ENGINE",
                "Executing controlled retry attempt #" + attempt.getAttemptNumber(),
                Map.of(
                        "attemptNumber", attempt.getAttemptNumber(),
                        "backoffDelayMs", attempt.getBackoffDelayMs(),
                        "providerCode", provider.getCode()),
                now);

        transactionEventService.recordEvent(
                tx,
                EventType.PROVIDER_DISPATCHED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "RECOVERY_ENGINE",
                "Recovery dispatch to " + provider.getCode() + " (attempt #" + attempt.getAttemptNumber() + ")",
                Map.of("providerCode", provider.getCode(), "attemptNumber", attempt.getAttemptNumber()),
                now);

        ProviderResponse response = providerGatewayService.dispatchPayment(tx, scenario, attempt);
        Instant responseTime = response.getReceivedAt() != null ? response.getReceivedAt() : Instant.now(clock);

        Map<String, Object> responseMeta = new LinkedHashMap<>();
        responseMeta.put("providerCode", provider.getCode());
        responseMeta.put("attemptNumber", attempt.getAttemptNumber());
        responseMeta.put("outcome", response.getOutcome().name());
        responseMeta.put("responseCode", String.valueOf(response.getResponseCode()));
        responseMeta.put("latencyMs", response.getLatencyMs());

        transactionEventService.recordEvent(
                tx,
                EventType.PROVIDER_RESPONSE_RECEIVED,
                TransactionStatus.PROCESSING,
                TransactionStatus.PROCESSING,
                correlationId,
                "RECOVERY_ENGINE",
                "Recovery retry #" + attempt.getAttemptNumber() + " outcome=" + response.getOutcome(),
                responseMeta,
                responseTime);

        return switch (response.getOutcome()) {
            case SUCCESS -> {
                tx.transitionTo(TransactionStatus.SUCCESS, responseTime, null, response.getProviderReference());
                transactionRepository.save(tx);

                attempt.setStatus(RetryStatus.SUCCEEDED);
                attempt.setCompletedAt(responseTime);
                retryAttemptRepository.save(attempt);

                transactionEventService.recordEvent(
                        tx,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.SUCCESS,
                        correlationId,
                        "RECOVERY_ENGINE",
                        "Transaction recovered successfully on retry attempt #" + attempt.getAttemptNumber(),
                        responseMeta,
                        responseTime);
                auditLogService.record(
                        "RECOVERY_ENGINE",
                        "RECOVERY_RETRY_SUCCEEDED",
                        TransactionEventService.AGGREGATE_TYPE,
                        tx.getId(),
                        correlationId,
                        responseMeta,
                        responseTime);

                yield new RecoveryActionResult(
                        tx.getId(),
                        tx.getReferenceCode(),
                        "RETRY_SUCCEEDED",
                        TransactionStatus.SUCCESS,
                        attempt.getAttemptNumber(),
                        attempt.getBackoffDelayMs(),
                        null,
                        null,
                        "Recovered on retry attempt #" + attempt.getAttemptNumber());
            }
            case FAILURE -> {
                tx.transitionTo(
                        TransactionStatus.FAILED,
                        responseTime,
                        response.getResponseMessage(),
                        response.getProviderReference());
                transactionRepository.save(tx);

                attempt.setStatus(RetryStatus.FAILED);
                attempt.setCompletedAt(responseTime);
                attempt.setErrorCode(response.getResponseCode());
                attempt.setErrorMessage(response.getResponseMessage());
                retryAttemptRepository.save(attempt);

                transactionEventService.recordEvent(
                        tx,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.FAILED,
                        correlationId,
                        "RECOVERY_ENGINE",
                        "Retry attempt #" + attempt.getAttemptNumber() + " failed: " + response.getResponseCode(),
                        responseMeta,
                        responseTime);
                auditLogService.record(
                        "RECOVERY_ENGINE",
                        "RECOVERY_RETRY_FAILED",
                        TransactionEventService.AGGREGATE_TYPE,
                        tx.getId(),
                        correlationId,
                        responseMeta,
                        responseTime);

                if (attempt.getAttemptNumber() >= effectiveMax) {
                    yield routeToDeadLetter(
                            tx,
                            "MAX_RETRIES_EXCEEDED",
                            attempt.getAttemptNumber(),
                            response.getResponseCode(),
                            response.getResponseMessage(),
                            responseTime,
                            correlationId);
                }

                RecoveryActionResult nextScheduled = scheduleNextOrDeadLetter(
                        tx, responseTime, correlationId, response.getResponseCode(), response.getResponseMessage());
                yield new RecoveryActionResult(
                        tx.getId(),
                        tx.getReferenceCode(),
                        "RETRY_FAILED_RESCHEDULED",
                        TransactionStatus.FAILED,
                        nextScheduled.attemptNumber(),
                        nextScheduled.backoffDelayMs(),
                        nextScheduled.nextScheduledAt(),
                        null,
                        "Attempt #" + attempt.getAttemptNumber() + " failed; scheduled attempt #"
                                + nextScheduled.attemptNumber() + " with backoff " + nextScheduled.backoffDelayMs() + "ms");
            }
            case PENDING -> {
                tx.transitionTo(TransactionStatus.PENDING, responseTime, null, response.getProviderReference());
                transactionRepository.save(tx);

                attempt.setCompletedAt(responseTime);
                attempt.setErrorCode(response.getResponseCode());
                attempt.setErrorMessage("Awaiting provider verification");
                retryAttemptRepository.save(attempt);

                transactionEventService.recordEvent(
                        tx,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.PENDING,
                        correlationId,
                        "RECOVERY_ENGINE",
                        "Retry attempt #" + attempt.getAttemptNumber() + " returned PENDING; verify before retrying",
                        responseMeta,
                        responseTime);
                yield new RecoveryActionResult(
                        tx.getId(),
                        tx.getReferenceCode(),
                        "RETRY_PENDING_VERIFICATION_REQUIRED",
                        TransactionStatus.PENDING,
                        attempt.getAttemptNumber(),
                        attempt.getBackoffDelayMs(),
                        null,
                        null,
                        "Provider returned PENDING; outcome verification required before further retries");
            }
            case TIMEOUT -> {
                tx.transitionTo(TransactionStatus.RECONCILIATION_REQUIRED, responseTime, null, null);
                transactionRepository.save(tx);

                attempt.setCompletedAt(responseTime);
                attempt.setErrorCode(response.getResponseCode());
                attempt.setErrorMessage("Timed out; verification required before any retry");
                retryAttemptRepository.save(attempt);

                transactionEventService.recordEvent(
                        tx,
                        EventType.STATUS_CHANGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "RECOVERY_ENGINE",
                        "Retry attempt #" + attempt.getAttemptNumber() + " timed out; flagged for verification",
                        responseMeta,
                        responseTime);
                transactionEventService.recordEvent(
                        tx,
                        EventType.RECONCILIATION_FLAGGED,
                        TransactionStatus.PROCESSING,
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        correlationId,
                        "RECOVERY_ENGINE",
                        "Timeout during recovery; verify provider outcome before retrying",
                        responseMeta,
                        responseTime);
                yield new RecoveryActionResult(
                        tx.getId(),
                        tx.getReferenceCode(),
                        "RETRY_TIMEOUT_RECONCILIATION_REQUIRED",
                        TransactionStatus.RECONCILIATION_REQUIRED,
                        attempt.getAttemptNumber(),
                        attempt.getBackoffDelayMs(),
                        null,
                        null,
                        "Provider timed out during retry; flagged for status verification");
            }
        };
    }

    private RecoveryActionResult scheduleNextOrDeadLetter(
            Transaction tx,
            Instant now,
            String correlationId,
            String lastErrorCode,
            String lastErrorMessage) {
        int effectiveMax = backoffPolicy.effectiveMaxRetries(tx.getPaymentProvider().getMaxRetryAttempts());
        int nextAttemptNumber = retryAttemptRepository.findMaxAttemptNumberByTransactionId(tx.getId()) + 1;

        if (nextAttemptNumber > effectiveMax) {
            return routeToDeadLetter(
                    tx,
                    "MAX_RETRIES_EXCEEDED",
                    nextAttemptNumber - 1,
                    lastErrorCode,
                    lastErrorMessage,
                    now,
                    correlationId);
        }

        long delayMs = backoffPolicy.computeDelayMs(nextAttemptNumber);
        Instant scheduledAt = now.plusMillis(delayMs);

        RetryAttempt scheduled = retryAttemptRepository.save(new RetryAttempt(
                tx, nextAttemptNumber, RetryStatus.SCHEDULED, delayMs, scheduledAt));

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("attemptNumber", nextAttemptNumber);
        meta.put("backoffDelayMs", delayMs);
        meta.put("scheduledAt", scheduledAt.toString());
        meta.put("maxRetryAttempts", effectiveMax);

        transactionEventService.recordEvent(
                tx,
                EventType.RETRY_SCHEDULED,
                tx.getStatus(),
                tx.getStatus(),
                correlationId,
                "RECOVERY_ENGINE",
                "Scheduled retry attempt #" + nextAttemptNumber + " after " + delayMs + "ms backoff",
                meta,
                now);

        auditLogService.record(
                "RECOVERY_ENGINE",
                "RETRY_SCHEDULED",
                TransactionEventService.AGGREGATE_TYPE,
                tx.getId(),
                correlationId,
                meta,
                now);

        return new RecoveryActionResult(
                tx.getId(),
                tx.getReferenceCode(),
                "RETRY_SCHEDULED",
                tx.getStatus(),
                scheduled.getAttemptNumber(),
                delayMs,
                scheduledAt,
                null,
                "Scheduled retry attempt #" + nextAttemptNumber + " with backoff " + delayMs + "ms");
    }

    private RecoveryActionResult routeToDeadLetter(
            Transaction tx,
            String failureCategory,
            int totalAttempts,
            String lastErrorCode,
            String lastErrorMessage,
            Instant now,
            String correlationId) {
        Optional<DeadLetterEntry> existing = deadLetterEntryRepository.findByTransactionId(tx.getId());
        if (existing.isPresent()) {
            return new RecoveryActionResult(
                    tx.getId(),
                    tx.getReferenceCode(),
                    "ALREADY_DEAD_LETTERED",
                    tx.getStatus(),
                    totalAttempts,
                    null,
                    null,
                    existing.get().getId(),
                    "Transaction already dead-lettered");
        }

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("transactionId", tx.getId().toString());
        snapshot.put("referenceCode", tx.getReferenceCode());
        snapshot.put("providerCode", tx.getPaymentProvider().getCode());
        snapshot.put("amount", tx.getAmount().toPlainString());
        snapshot.put("currency", tx.getCurrency());
        snapshot.put("totalAttempts", totalAttempts);
        snapshot.put("failureCategory", failureCategory);
        snapshot.put("lastErrorCode", lastErrorCode);
        snapshot.put("lastErrorMessage", lastErrorMessage);

        DeadLetterEntry dlq = deadLetterEntryRepository.save(new DeadLetterEntry(
                tx,
                tx.getPaymentProvider(),
                failureCategory,
                totalAttempts,
                lastErrorCode,
                lastErrorMessage,
                toJson(snapshot),
                now));

        transactionEventService.recordEvent(
                tx,
                EventType.DEAD_LETTERED,
                tx.getStatus(),
                tx.getStatus(),
                correlationId,
                "RECOVERY_ENGINE",
                "Routed transaction to Dead Letter Queue (" + failureCategory + " after " + totalAttempts + " retries)",
                snapshot,
                now);

        auditLogService.record(
                "RECOVERY_ENGINE",
                "DEAD_LETTERED",
                TransactionEventService.AGGREGATE_TYPE,
                tx.getId(),
                correlationId,
                snapshot,
                now);

        log.warn(
                "Routed transaction id={} ref={} to Dead Letter Queue id={} category={} attempts={}",
                tx.getId(),
                tx.getReferenceCode(),
                dlq.getId(),
                failureCategory,
                totalAttempts);

        return new RecoveryActionResult(
                tx.getId(),
                tx.getReferenceCode(),
                "DEAD_LETTERED",
                tx.getStatus(),
                totalAttempts,
                null,
                null,
                dlq.getId(),
                "Retry budget exhausted (" + totalAttempts + " attempts); routed to Dead Letter Queue");
    }

    private void recordResolutionEvents(
            Transaction tx,
            TransactionStatus fromStatus,
            TransactionStatus toStatus,
            String correlationId,
            Instant verifiedAt,
            Map<String, Object> meta) {
        transactionEventService.recordEvent(
                tx,
                EventType.STATUS_CHANGED,
                fromStatus,
                toStatus,
                correlationId,
                "RECOVERY_VERIFIER",
                "Resolved uncertain transaction to " + toStatus + " via provider verification",
                meta,
                verifiedAt);
        if (fromStatus == TransactionStatus.RECONCILIATION_REQUIRED) {
            transactionEventService.recordEvent(
                    tx,
                    EventType.RECONCILIATION_RESOLVED,
                    fromStatus,
                    toStatus,
                    correlationId,
                    "RECOVERY_VERIFIER",
                    "Reconciliation resolved via recovery verifier to " + toStatus,
                    meta,
                    verifiedAt);
        }
    }

    private boolean isUncertainStatus(TransactionStatus status) {
        return status == TransactionStatus.PENDING || status == TransactionStatus.RECONCILIATION_REQUIRED;
    }

    private String resolveCorrelationId() {
        String mdcId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return (mdcId != null && !mdcId.isBlank()) ? mdcId : UUID.randomUUID().toString();
    }

    private String toJson(Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
