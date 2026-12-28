package com.flowguard.backend.modules.idempotency.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.IdempotencyConflictException;
import com.flowguard.backend.common.exception.IdempotencyInProgressException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.modules.idempotency.dto.IdempotencyRecordResponse;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.service.RequestHashCalculator.CanonicalRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Database-backed idempotency coordinator using PostgreSQL's unique constraint on
 * {@code idempotency_records.idempotency_key} and {@code REQUIRES_NEW} claim/completion
 * transactions to serialize concurrent duplicate requests safely.
 */
@Service
public class IdempotencyServiceImpl implements IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyServiceImpl.class);
    private static final Pattern VALID_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9._:-]{1,128}$");

    private final IdempotencyStore idempotencyStore;
    private final RequestHashCalculator requestHashCalculator;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Duration ttl;
    private final Duration inProgressStaleTimeout;
    private final int inProgressWaitAttempts;
    private final long inProgressWaitMs;

    @Autowired
    public IdempotencyServiceImpl(
            IdempotencyStore idempotencyStore,
            RequestHashCalculator requestHashCalculator,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${flowguard.idempotency.ttl-hours:24}") long ttlHours,
            @Value("${flowguard.idempotency.in-progress-wait-attempts:20}") int inProgressWaitAttempts,
            @Value("${flowguard.idempotency.in-progress-wait-ms:25}") long inProgressWaitMs,
            @Value("${flowguard.idempotency.in-progress-stale-seconds:60}") long inProgressStaleSeconds) {
        this.idempotencyStore = idempotencyStore;
        this.requestHashCalculator = requestHashCalculator;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.ttl = Duration.ofHours(ttlHours);
        this.inProgressStaleTimeout = Duration.ofSeconds(Math.max(1L, inProgressStaleSeconds));
        this.inProgressWaitAttempts = Math.max(1, inProgressWaitAttempts);
        this.inProgressWaitMs = Math.max(0L, inProgressWaitMs);
    }

    /** Convenience constructor preserving compatibility with existing unit tests. */
    public IdempotencyServiceImpl(
            IdempotencyStore idempotencyStore,
            RequestHashCalculator requestHashCalculator,
            ObjectMapper objectMapper,
            Clock clock,
            long ttlHours,
            int inProgressWaitAttempts,
            long inProgressWaitMs) {
        this(idempotencyStore, requestHashCalculator, objectMapper, clock, ttlHours, inProgressWaitAttempts, inProgressWaitMs, 60L);
    }

    @Override
    public <T> IdempotencyExecutionResult<T> execute(
            String rawIdempotencyKey,
            String endpoint,
            Object requestPayload,
            int successHttpStatus,
            Class<T> responseType,
            Function<T, UUID> transactionIdExtractor,
            Supplier<T> action) {

        if (rawIdempotencyKey == null || rawIdempotencyKey.isBlank()) {
            return IdempotencyExecutionResult.fresh(action.get(), successHttpStatus, null);
        }

        String key = validateKey(rawIdempotencyKey);
        CanonicalRequest fingerprint = requestHashCalculator.fingerprint(endpoint, requestPayload);

        for (int attempt = 0; attempt < 2; attempt++) {
            Instant expiresAt = Instant.now(clock).plus(ttl);
            IdempotencyRecord claimed = null;
            try {
                claimed = idempotencyStore.claim(
                        key,
                        fingerprint.sha256Hex(),
                        fingerprint.canonicalJson(),
                        endpoint,
                        expiresAt);
            } catch (DataIntegrityViolationException duplicateKeyEx) {
                log.debug("Idempotency key '{}' already claimed; resolving existing record", key);
                Optional<IdempotencyExecutionResult<T>> resolved = resolveDuplicate(
                        key,
                        fingerprint.sha256Hex(),
                        endpoint,
                        responseType);
                if (resolved.isPresent()) {
                    return resolved.get();
                }
                // Existing IN_PROGRESS claim was released due to an earlier failure; retry claim once
            }

            if (claimed != null) {
                return executeAsOwner(
                        claimed,
                        key,
                        successHttpStatus,
                        transactionIdExtractor,
                        action);
            }
        }

        throw new IdempotencyInProgressException(key);
    }

    @Override
    public IdempotencyRecordResponse getByKey(String idempotencyKey) {
        String key = validateKey(idempotencyKey);
        IdempotencyRecord record = idempotencyStore.findWithTransaction(key)
                .orElseThrow(() -> new ResourceNotFoundException("IdempotencyRecord", key));
        return IdempotencyRecordResponse.fromEntity(record);
    }

    private <T> IdempotencyExecutionResult<T> executeAsOwner(
            IdempotencyRecord claimed,
            String key,
            int successHttpStatus,
            Function<T, UUID> transactionIdExtractor,
            Supplier<T> action) {
        try {
            T result = action.get();
            UUID transactionId = transactionIdExtractor != null ? transactionIdExtractor.apply(result) : null;
            String serializedResponse = serializeResponse(result);
            idempotencyStore.markCompleted(claimed.getId(), transactionId, successHttpStatus, serializedResponse);
            log.info("Completed idempotent execution key={} txId={}", key, transactionId);
            return IdempotencyExecutionResult.fresh(result, successHttpStatus, key);
        } catch (RuntimeException ex) {
            log.warn("Releasing idempotency claim key={} after failed execution: {}", key, ex.getMessage());
            try {
                idempotencyStore.releaseClaim(claimed.getId());
            } catch (RuntimeException cleanupEx) {
                log.error("Failed to release idempotency claim id={}", claimed.getId(), cleanupEx);
            }
            throw ex;
        }
    }

    private <T> Optional<IdempotencyExecutionResult<T>> resolveDuplicate(
            String key,
            String incomingHash,
            String endpoint,
            Class<T> responseType) {
        for (int poll = 0; poll < inProgressWaitAttempts; poll++) {
            Optional<IdempotencyRecord> existingOpt = idempotencyStore.findWithTransaction(key);
            if (existingOpt.isEmpty()) {
                return Optional.empty();
            }

            IdempotencyRecord existing = existingOpt.get();
            Instant now = Instant.now(clock);

            // Enforce idempotency TTL expiration: safely purge expired key so caller can re-claim fresh
            if (existing.getExpiresAt() != null && !existing.getExpiresAt().isAfter(now)) {
                boolean deleted = idempotencyStore.deleteIfExpired(existing.getId(), now);
                log.info("Expired idempotency key '{}' (expiredAt={}) purged={}; permitting fresh claim",
                        key, existing.getExpiresAt(), deleted);
                return Optional.empty();
            }

            UUID txId = existing.getTransaction() != null ? existing.getTransaction().getId() : null;

            // Reject reuse of the same key with a different payload or endpoint immediately
            if (!existing.getRequestHash().equals(incomingHash) || !existing.getEndpoint().equals(endpoint)) {
                idempotencyStore.recordTransactionEvent(
                        txId,
                        EventType.IDEMPOTENCY_CONFLICT,
                        "Rejected reuse of Idempotency-Key '" + key + "' with a different request payload");
                throw new IdempotencyConflictException(key);
            }

            if (existing.getStatus() == IdempotencyStatus.COMPLETED) {
                T cachedBody = deserializeResponse(existing.getResponsePayload(), responseType);
                int status = existing.getResponseHttpStatus() != null ? existing.getResponseHttpStatus() : 200;
                idempotencyStore.recordTransactionEvent(
                        txId,
                        EventType.IDEMPOTENCY_REPLAYED,
                        "Replayed cached response for Idempotency-Key '" + key + "'");
                log.info("Replayed idempotent response for key={} txId={}", key, txId);
                return Optional.of(IdempotencyExecutionResult.replayed(cachedBody, status, key));
            }

            if (existing.getStatus() == IdempotencyStatus.FAILED) {
                throw new IdempotencyConflictException(key);
            }

            // Recover orphaned IN_PROGRESS claim left behind by an earlier process crash
            Instant staleCutoff = now.minus(inProgressStaleTimeout);
            if (existing.getStatus() == IdempotencyStatus.IN_PROGRESS
                    && existing.getCreatedAt() != null
                    && existing.getCreatedAt().isBefore(staleCutoff)) {
                boolean recovered = idempotencyStore.releaseStaleInProgress(existing.getId(), staleCutoff);
                if (recovered) {
                    log.warn("Recovered stale IN_PROGRESS idempotency claim key={} createdAt={}",
                            key, existing.getCreatedAt());
                    return Optional.empty();
                }
            }

            // Still IN_PROGRESS by concurrent winner thread: wait briefly before re-checking
            if (poll + 1 < inProgressWaitAttempts && inProgressWaitMs > 0) {
                sleepBriefly(inProgressWaitMs);
            }
        }

        throw new IdempotencyInProgressException(key);
    }

    private String validateKey(String rawKey) {
        String trimmed = rawKey.trim();
        if (!VALID_KEY_PATTERN.matcher(trimmed).matches()) {
            throw new BadRequestException(
                    "Idempotency-Key must be 1-128 characters containing only letters, digits, '.', '_', ':', or '-'");
        }
        return trimmed;
    }

    private String serializeResponse(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotent response payload", ex);
        }
    }

    private <T> T deserializeResponse(String payload, Class<T> responseType) {
        try {
            return objectMapper.readValue(payload, responseType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotent response payload", ex);
        }
    }

    private void sleepBriefly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for in-flight idempotent request", ex);
        }
    }
}
