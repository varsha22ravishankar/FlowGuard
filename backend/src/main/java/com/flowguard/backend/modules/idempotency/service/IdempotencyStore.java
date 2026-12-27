package com.flowguard.backend.modules.idempotency.service;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.config.CorrelationIdFilter;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import com.flowguard.backend.modules.idempotency.repository.IdempotencyRecordRepository;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import com.flowguard.backend.modules.transaction.repository.TransactionRepository;
import java.time.Clock;
import java.time.Instant;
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
    private final TransactionEventRepository transactionEventRepository;
    private final Clock clock;

    public IdempotencyStore(
            IdempotencyRecordRepository idempotencyRecordRepository,
            TransactionRepository transactionRepository,
            TransactionEventRepository transactionEventRepository,
            Clock clock) {
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.transactionRepository = transactionRepository;
        this.transactionEventRepository = transactionEventRepository;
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
    public void recordTransactionEvent(UUID transactionId, EventType eventType, String details) {
        if (transactionId == null) {
            return;
        }
        Optional<Transaction> txOpt = transactionRepository.findById(transactionId);
        if (txOpt.isEmpty()) {
            return;
        }
        Transaction tx = txOpt.get();
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        transactionEventRepository.save(new TransactionEvent(
                tx,
                eventType,
                tx.getStatus(),
                tx.getStatus(),
                correlationId,
                "IDEMPOTENCY_GUARD",
                details,
                Instant.now(clock)));
    }
}
