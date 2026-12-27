package com.flowguard.backend.modules.provider.dto;

import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing a configured payment provider.
 */
public record PaymentProviderResponse(
        UUID id,
        String code,
        String name,
        ProviderStatus status,
        int baseLatencyMs,
        BigDecimal failureRate,
        BigDecimal timeoutRate,
        int maxRetryAttempts,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {

    public static PaymentProviderResponse fromEntity(PaymentProvider entity) {
        return new PaymentProviderResponse(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getStatus(),
                entity.getBaseLatencyMs(),
                entity.getFailureRate(),
                entity.getTimeoutRate(),
                entity.getMaxRetryAttempts(),
                entity.isActive(),
                entity.getCreatedAt(),
                entity.getUpdatedAt());
    }
}
