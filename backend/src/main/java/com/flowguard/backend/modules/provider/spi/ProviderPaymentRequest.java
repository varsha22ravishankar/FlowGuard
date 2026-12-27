package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.enums.ProviderStatus;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Outbound request sent to a {@link PaymentProvider} implementation when dispatching a payment.
 */
public record ProviderPaymentRequest(
        UUID transactionId,
        String referenceCode,
        String providerCode,
        ProviderStatus providerStatus,
        int baseLatencyMs,
        BigDecimal failureRate,
        BigDecimal timeoutRate,
        BigDecimal amount,
        String currency,
        String payerIdentifier,
        String payeeIdentifier,
        String correlationId,
        SimulationScenario simulationScenario) {
}
