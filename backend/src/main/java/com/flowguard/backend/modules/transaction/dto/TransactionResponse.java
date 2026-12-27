package com.flowguard.backend.modules.transaction.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * External API representation of a FlowGuard transaction.
 * Decouples REST responses from JPA persistence entities.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransactionResponse(
        UUID id,
        String referenceCode,
        String idempotencyKey,
        String providerCode,
        String providerName,
        String payerIdentifier,
        String payeeIdentifier,
        BigDecimal amount,
        String currency,
        TransactionStatus status,
        Set<TransactionStatus> allowedNextStatuses,
        String providerTransactionRef,
        String correlationId,
        String failureReason,
        int retryCount,
        Map<String, Object> metadata,
        Instant completedAt,
        Instant createdAt,
        Instant updatedAt) {
}
