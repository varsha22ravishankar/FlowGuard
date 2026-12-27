package com.flowguard.backend.modules.provider.dto;

import com.flowguard.backend.common.enums.CircuitBreakerState;
import com.flowguard.backend.common.enums.ProviderStatus;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Combined configuration, live SPI health probe, circuit-breaker state, and recorded
 * telemetry metrics for a payment provider.
 */
public record ProviderHealthResponse(
        String code,
        String name,
        String providerType,
        ProviderStatus configuredStatus,
        String operationalStatus,
        CircuitBreakerState circuitBreakerState,
        int consecutiveFailures,
        boolean active,
        boolean simulated,
        int baseLatencyMs,
        BigDecimal configuredFailureRate,
        BigDecimal configuredTimeoutRate,
        long totalRequests,
        long successCount,
        long failureCount,
        long timeoutCount,
        long pendingCount,
        BigDecimal observedSuccessRate,
        Double averageLatencyMs,
        Instant checkedAt,
        String details) {
}
