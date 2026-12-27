package com.flowguard.backend.modules.transaction.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.monitoring.service.OutboxService;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionMapper;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import com.flowguard.backend.modules.transaction.entity.TransactionEvent;
import com.flowguard.backend.modules.transaction.repository.TransactionEventRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authoritative append-only event recorder for the Transaction aggregate.
 *
 * <p>Guarantees deterministic per-transaction ordering via a monotonically increasing
 * {@code sequenceNumber} and atomically writes a matching {@code OutboxEvent} in the
 * exact same database transaction so transaction state, event history, and future Kafka
 * outbox publication can never diverge.</p>
 */
@Service
public class TransactionEventService {

    public static final String AGGREGATE_TYPE = "Transaction";

    private final TransactionEventRepository transactionEventRepository;
    private final OutboxService outboxService;
    private final TransactionMapper transactionMapper;
    private final ObjectMapper objectMapper;

    public TransactionEventService(
            TransactionEventRepository transactionEventRepository,
            OutboxService outboxService,
            TransactionMapper transactionMapper,
            ObjectMapper objectMapper) {
        this.transactionEventRepository = transactionEventRepository;
        this.outboxService = outboxService;
        this.transactionMapper = transactionMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public TransactionEvent recordEvent(
            Transaction transaction,
            EventType eventType,
            TransactionStatus fromStatus,
            TransactionStatus toStatus,
            String correlationId,
            String actor,
            String details,
            Map<String, Object> metadata,
            Instant occurredAt) {

        long nextSequence = transactionEventRepository
                .findMaxSequenceNumberByTransactionId(transaction.getId()) + 1L;
        String serializedMetadata = serializeMetadata(metadata);

        TransactionEvent event = new TransactionEvent(
                transaction,
                nextSequence,
                eventType,
                fromStatus,
                toStatus,
                correlationId,
                actor,
                details,
                serializedMetadata,
                occurredAt);
        TransactionEvent saved = transactionEventRepository.saveAndFlush(event);

        Map<String, Object> outboxPayload = new LinkedHashMap<>();
        outboxPayload.put("eventId", saved.getId().toString());
        outboxPayload.put("referenceCode", transaction.getReferenceCode());
        outboxPayload.put("fromStatus", fromStatus != null ? fromStatus.name() : null);
        outboxPayload.put("toStatus", toStatus != null ? toStatus.name() : null);
        outboxPayload.put("actor", actor);
        outboxPayload.put("details", details);
        if (metadata != null && !metadata.isEmpty()) {
            outboxPayload.put("metadata", metadata);
        }

        outboxService.enqueue(
                AGGREGATE_TYPE,
                transaction.getId(),
                nextSequence,
                eventType,
                OutboxService.TRANSACTION_EVENTS_TOPIC,
                correlationId,
                occurredAt,
                outboxPayload);

        return saved;
    }

    @Transactional(readOnly = true)
    public List<TransactionEventResponse> getEventsForTransaction(UUID transactionId, EventType filterType) {
        List<TransactionEvent> events = (filterType != null)
                ? transactionEventRepository
                        .findByTransactionIdAndEventTypeOrderBySequenceNumberAsc(transactionId, filterType)
                : transactionEventRepository
                        .findByTransactionIdOrderBySequenceNumberAsc(transactionId);
        return events.stream()
                .map(transactionMapper::toEventResponse)
                .toList();
    }

    private String serializeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize transaction event metadata", ex);
        }
    }
}
