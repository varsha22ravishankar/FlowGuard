package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing an append-only audit log record.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditLogResponse(
        UUID id,
        UUID actorUserId,
        String actorIdentifier,
        String action,
        String entityType,
        UUID entityId,
        String correlationId,
        String ipAddress,
        String details,
        Instant occurredAt,
        Instant createdAt) {

    public static AuditLogResponse fromEntity(AuditLog entity) {
        return new AuditLogResponse(
                entity.getId(),
                entity.getActor() != null ? entity.getActor().getId() : null,
                entity.getActorIdentifier(),
                entity.getAction(),
                entity.getEntityType(),
                entity.getEntityId(),
                entity.getCorrelationId(),
                entity.getIpAddress(),
                entity.getDetails(),
                entity.getOccurredAt(),
                entity.getCreatedAt());
    }
}
