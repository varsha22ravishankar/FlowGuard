package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.OutboxEventStatus;
import com.flowguard.backend.modules.monitoring.entity.OutboxEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO exposing a Transactional Outbox entry ready for future broker/Kafka relay.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OutboxEventResponse(
        UUID id,
        String aggregateType,
        UUID aggregateId,
        long sequenceNumber,
        String eventType,
        String topic,
        String partitionKey,
        String payload,
        String headers,
        OutboxEventStatus status,
        int retryCount,
        Instant nextAttemptAt,
        Instant publishedAt,
        Instant createdAt) {

    public static OutboxEventResponse fromEntity(OutboxEvent entity) {
        return new OutboxEventResponse(
                entity.getId(),
                entity.getAggregateType(),
                entity.getAggregateId(),
                entity.getSequenceNumber(),
                entity.getEventType(),
                entity.getTopic(),
                entity.getPartitionKey(),
                entity.getPayload(),
                entity.getHeaders(),
                entity.getStatus(),
                entity.getRetryCount(),
                entity.getNextAttemptAt(),
                entity.getPublishedAt(),
                entity.getCreatedAt());
    }
}
