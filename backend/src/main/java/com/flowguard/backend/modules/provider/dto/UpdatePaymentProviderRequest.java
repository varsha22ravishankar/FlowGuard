package com.flowguard.backend.modules.provider.dto;

import com.flowguard.backend.common.enums.ProviderStatus;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request payload for tuning a simulated payment provider's operational state or
 * failure/timeout profile at runtime.
 */
public record UpdatePaymentProviderRequest(
        @Size(max = 120, message = "name must not exceed 120 characters")
        String name,

        ProviderStatus status,

        @Min(value = 0, message = "baseLatencyMs must be >= 0")
        @Max(value = 60000, message = "baseLatencyMs must be <= 60000")
        Integer baseLatencyMs,

        @DecimalMin(value = "0.0000", message = "failureRate must be >= 0")
        @DecimalMax(value = "1.0000", message = "failureRate must be <= 1")
        @Digits(integer = 1, fraction = 4)
        BigDecimal failureRate,

        @DecimalMin(value = "0.0000", message = "timeoutRate must be >= 0")
        @DecimalMax(value = "1.0000", message = "timeoutRate must be <= 1")
        @Digits(integer = 1, fraction = 4)
        BigDecimal timeoutRate,

        @Min(value = 0, message = "maxRetryAttempts must be >= 0")
        @Max(value = 10, message = "maxRetryAttempts must be <= 10")
        Integer maxRetryAttempts,

        Boolean active) {
}
