package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.enums.ProviderStatus;
import java.util.UUID;

/**
 * Outbound status verification query sent to a {@link PaymentProvider} before any
 * retry or settlement resolution is allowed on an ambiguous transaction.
 */
public record ProviderStatusCheckRequest(
        UUID transactionId,
        String referenceCode,
        String providerCode,
        ProviderStatus providerStatus,
        int baseLatencyMs,
        String providerReference,
        String correlationId) {
}
