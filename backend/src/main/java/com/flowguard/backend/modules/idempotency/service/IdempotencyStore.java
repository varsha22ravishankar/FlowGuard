package com.flowguard.backend.modules.idempotency.service;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.repository.IdempotencyRecordRepository;
import com.flowguard.backend.modules.monitoring.service.AuditLogService;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import com.flowguard.backend.modules.transaction.service.TransactionEventService;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Executes idempotency claim, lookup, completion, release, and audit-event writes in
 * isolated {@link Propagation#REQUIRES_NEW} database transactions so that:
 * <ul>
 *   <li>An {@code IN_PROGRESS} claim commits immediately and is visible to concurrent callers.</li>
 *   <li>A unique-constraint violation on {@code idempotency_key} rolls back cleanly without
 *       poisoning the caller's Hibernate session.</li>
 *   <li>Concurrent callers can poll the latest committed state across fresh read transactions.</li>
 * </ul>
 */
@Component
public class IdempotencyStore {

    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final TransactionRepository transactionRepository;
    private final TransactionEventService transactionEventService;
    private final AuditLogService auditLogService;
    private final Clock clock;

    public IdempotencyStore(
            IdempotencyRecordRepository idempotencyRecordRepository,
            TransactionRepository transactionRepository,
            TransactionEventService transactionEventService,
            AuditLogService auditLogService,
            Clock clock) {
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.transactionRepository = transactionRepository;
        this.transactionEventService = transactionEventService;
        this.auditLogService = auditLogService;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IdempotencyRecord claim(
            String idempotencyKey,
            String requestHash,
            String requestPayload,
            String endpoint,
            Instant expiresAt) {
        IdempotencyRecord record = new IdempotencyRecord(
                idempotencyKey,
                requestHash,
                endpoint,
                IdempotencyStatus.IN_PROGRESS,
                expiresAt);
        record.setRequestPayload(requestPayload);
        return idempotencyRecordRepository.saveAndFlush(record);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Optional<IdempotencyRecord> findWithTransaction(String idempotencyKey) {
        return idempotencyRecordRepository.findWithTransactionByIdempotencyKey(idempotencyKey);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markCompleted(UUID recordId, UUID transactionId, int httpStatus, String responsePayload) {
        IdempotencyRecord record = idempotencyRecordRepository.findById(recordId)
                .orElseThrow(() -> new IllegalStateException("Idempotency record missing during completion: " + recordId));
        record.setStatus(IdempotencyStatus.COMPLETED);
        record.setResponseHttpStatus(httpStatus);
        record.setResponsePayload(responsePayload);
        if (transactionId != null) {
            record.setTransaction(transactionRepository.getReferenceById(transactionId));
        }
        idempotencyRecordRepository.saveAndFlush(record);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseClaim(UUID recordId) {
        idempotencyRecordRepository.deleteById(recordId);
        idempotencyRecordRepository.flush();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean deleteIfExpired(UUID recordId, Instant now) {
        int deleted = idempotencyRecordRepository.deleteIfExpired(recordId, now);
        idempotencyRecordRepository.flush();
        return deleted > 0;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean releaseStaleInProgress(UUID recordId, Instant staleBefore) {
        int deleted = idempotencyRecordRepository.deleteIfStaleInProgress(
                recordId, IdempotencyStatus.IN_PROGRESS, staleBefore);
        idempotencyRecordRepository.flush();
        return deleted > 0;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int purgeExpired(Instant cutoff) {
        int deleted = idempotencyRecordRepository.deleteAllExpiredBefore(cutoff);
        idempotencyRecordRepository.flush();
        return deleted;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordTransactionEvent(UUID transactionId, EventType eventType, String details) {
        if (transactionId == null) {
            return;
        }
        // Acquire a PESSIMISTIC_WRITE row lock on the parent transaction so concurrent
        // idempotency replays serialize cleanly when allocating monotonic event sequence numbers.
        Optional<Transaction> txOpt = transactionRepository.findByIdForUpdate(transactionId);
        if (txOpt.isEmpty()) {
            return;
        }
        Transaction tx = txOpt.get();
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        Instant now = Instant.now(clock);
        transactionEventService.recordEvent(
                tx,
                eventType,
                tx.getStatus(),
                tx.getStatus(),
                correlationId,
                "IDEMPOTENCY_GUARD",
                details,
                Map.of("eventType", eventType.name(), "referenceCode", tx.getReferenceCode()),
                now);
        auditLogService.record(
                "IDEMPOTENCY_GUARD",
                eventType.name(),
                TransactionEventService.AGGREGATE_TYPE,
                tx.getId(),
                correlationId,
                Map.of("details", details, "referenceCode", tx.getReferenceCode()),
                now);
    }
}
