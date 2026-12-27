package com.flowguard.backend.modules.monitoring.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.modules.monitoring.dto.OutboxEventResponse;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import com.flowguard.backend.modules.monitoring.repository.OutboxEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists Transactional Outbox entries atomically inside the caller's database
 * transaction so future Kafka relays can publish ordered domain events without
 * dual-write inconsistencies.
 */
@Service
public class OutboxService {

    public static final String TRANSACTION_EVENTS_TOPIC = "flowguard.transactions.events";

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OutboxService(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public OutboxEvent enqueue(
            String aggregateType,
            UUID aggregateId,
            long sequenceNumber,
            EventType eventType,
            String topic,
            String correlationId,
            Instant occurredAt,
            Map<String, Object> payloadData) {

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("aggregateType", aggregateType);
        envelope.put("aggregateId", aggregateId.toString());
        envelope.put("sequenceNumber", sequenceNumber);
        envelope.put("eventType", eventType.name());
        envelope.put("correlationId", correlationId);
        envelope.put("occurredAt", occurredAt.toString());
        if (payloadData != null && !payloadData.isEmpty()) {
            envelope.put("data", payloadData);
        }

        Map<String, Object> headersMap = new LinkedHashMap<>();
        headersMap.put("correlationId", correlationId);
        headersMap.put("eventVersion", "1.0");
        headersMap.put("source", "flowguard-backend");

        OutboxEvent outboxEvent = new OutboxEvent(
                aggregateType,
                aggregateId,
                sequenceNumber,
                eventType.name(),
                topic,
                aggregateId.toString(),
                toJson(envelope),
                toJson(headersMap),
                occurredAt);
        return outboxEventRepository.save(outboxEvent);
    }

    @Transactional(readOnly = true)
    public List<OutboxEventResponse> getEventsForAggregate(String aggregateType, UUID aggregateId) {
        return outboxEventRepository
                .findByAggregateTypeAndAggregateIdOrderBySequenceNumberAsc(aggregateType, aggregateId)
                .stream()
                .map(OutboxEventResponse::fromEntity)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<OutboxEventResponse> getPendingEvents(int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 200);
        return outboxEventRepository
                .findByStatusAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
                        OutboxEventStatus.PENDING, Instant.now(clock), PageRequest.of(0, safeLimit))
                .stream()
                .map(OutboxEventResponse::fromEntity)
                .toList();
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox JSON payload", ex);
        }
    }
}
