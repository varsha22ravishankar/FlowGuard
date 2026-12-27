package com.flowguard.backend.modules.recovery.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.modules.recovery.entity.DeadLetterEntry;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing a Dead Letter Queue entry.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeadLetterResponse(
        UUID id,
        UUID transactionId,
        String transactionReferenceCode,
        String providerCode,
        DeadLetterStatus status,
        String failureCategory,
        int totalAttempts,
        String lastErrorCode,
        String lastErrorMessage,
        Instant deadLetteredAt,
        Instant resolvedAt,
        String resolutionNotes,
        Instant createdAt) {

    public static DeadLetterResponse fromEntity(DeadLetterEntry entity) {
        return new DeadLetterResponse(
                entity.getId(),
                entity.getTransaction().getId(),
                entity.getTransaction().getReferenceCode(),
                entity.getPaymentProvider().getCode(),
                entity.getStatus(),
                entity.getFailureCategory(),
                entity.getTotalAttempts(),
                entity.getLastErrorCode(),
                entity.getLastErrorMessage(),
                entity.getDeadLetteredAt(),
                entity.getResolvedAt(),
                entity.getResolutionNotes(),
                entity.getCreatedAt());
    }
}
