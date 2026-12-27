package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.enums.ProviderOutcome;
import java.time.Instant;

/**
 * Normalized response returned by a {@link PaymentProvider} for either a payment dispatch
 * or a transaction status verification query.
 */
public record ProviderExecutionResult(
        ProviderOutcome outcome,
        String providerReference,
        int httpStatusCode,
        String responseCode,
        String responseMessage,
        long latencyMs,
        String rawPayload,
        Instant receivedAt) {
}
