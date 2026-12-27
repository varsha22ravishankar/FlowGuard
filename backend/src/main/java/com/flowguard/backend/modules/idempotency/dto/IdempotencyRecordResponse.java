package com.flowguard.backend.modules.idempotency.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.IdempotencyStatus;
import com.flowguard.backend.modules.idempotency.entity.IdempotencyRecord;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing a persisted idempotency record for inspection and audit.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IdempotencyRecordResponse(
        UUID id,
        String idempotencyKey,
        String requestHash,
        String requestPayload,
        String endpoint,
        IdempotencyStatus status,
        Integer responseHttpStatus,
        UUID transactionId,
        Instant expiresAt,
        Instant createdAt,
        Instant updatedAt) {

    public static IdempotencyRecordResponse fromEntity(IdempotencyRecord entity) {
        return new IdempotencyRecordResponse(
                entity.getId(),
                entity.getIdempotencyKey(),
                entity.getRequestHash(),
                entity.getRequestPayload(),
                entity.getEndpoint(),
                entity.getStatus(),
                entity.getResponseHttpStatus(),
                entity.getTransaction() != null ? entity.getTransaction().getId() : null,
                entity.getExpiresAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }
}
