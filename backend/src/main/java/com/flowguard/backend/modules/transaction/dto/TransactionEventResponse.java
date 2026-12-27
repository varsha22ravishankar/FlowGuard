package com.flowguard.backend.modules.transaction.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.TransactionStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * External API representation of an append-only transaction lifecycle event.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransactionEventResponse(
        UUID id,
        UUID transactionId,
        long sequenceNumber,
        EventType eventType,
        TransactionStatus fromStatus,
        TransactionStatus toStatus,
        String correlationId,
        String actor,
        String details,
        Map<String, Object> metadata,
        Instant occurredAt) {
}
