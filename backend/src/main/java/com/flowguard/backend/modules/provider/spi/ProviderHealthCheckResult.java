package com.flowguard.backend.modules.provider.spi;

import java.time.Instant;

/**
 * Live health probe result reported by a {@link PaymentProvider} implementation.
 */
public record ProviderHealthCheckResult(
        String providerCode,
        String providerType,
        String operationalStatus,
        boolean simulated,
        Instant checkedAt,
        String details) {
}
