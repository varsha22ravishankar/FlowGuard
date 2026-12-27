package com.flowguard.backend.modules.recovery.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing a recorded recovery retry attempt for a transaction.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RetryAttemptResponse(
        UUID id,
        UUID transactionId,
        int attemptNumber,
        RetryStatus status,
        long backoffDelayMs,
        Instant scheduledAt,
        Instant executedAt,
        Instant completedAt,
        String errorCode,
        String errorMessage,
        Instant createdAt) {

    public static RetryAttemptResponse fromEntity(RetryAttempt entity) {
        return new RetryAttemptResponse(
                entity.getId(),
                entity.getTransaction().getId(),
                entity.getAttemptNumber(),
                entity.getStatus(),
                entity.getBackoffDelayMs(),
                entity.getScheduledAt(),
                entity.getExecutedAt(),
                entity.getCompletedAt(),
                entity.getErrorCode(),
                entity.getErrorMessage(),
                entity.getCreatedAt());
    }
}
