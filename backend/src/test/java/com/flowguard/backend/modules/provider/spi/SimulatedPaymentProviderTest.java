package com.flowguard.backend.modules.provider.spi;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.enums.ProviderStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SimulatedPaymentProviderTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T17:00:00Z");

    private AtomicReference<Double> nextRoll;
    private SimulatedPaymentProvider provider;

    @BeforeEach
    void setUp() {
        nextRoll = new AtomicReference<>(0.99);
        provider = new SimulatedPaymentProvider(
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                new ObjectMapper(),
                () -> nextRoll.get());
    }

    @Test
    void supportsDeterministicSuccessFailurePendingAndTimeoutScenarios() {
        ProviderExecutionResult success = provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.SUCCESS));
        assertThat(success.outcome()).isEqualTo(ProviderOutcome.SUCCESS);
        assertThat(success.httpStatusCode()).isEqualTo(200);
        assertThat(success.providerReference()).startsWith("SIM-");

        ProviderExecutionResult failure = provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.FAILURE));
        assertThat(failure.outcome()).isEqualTo(ProviderOutcome.FAILURE);
        assertThat(failure.httpStatusCode()).isEqualTo(422);

        ProviderExecutionResult pending = provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.PENDING));
        assertThat(pending.outcome()).isEqualTo(ProviderOutcome.PENDING);
        assertThat(pending.httpStatusCode()).isEqualTo(202);

        ProviderExecutionResult timeout = provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.TIMEOUT));
        assertThat(timeout.outcome()).isEqualTo(ProviderOutcome.TIMEOUT);
        assertThat(timeout.httpStatusCode()).isEqualTo(504);
        assertThat(timeout.providerReference()).isNull();
    }

    @Test
    void timeoutThenSuccessAndTimeoutThenFailureVerifyAuthoritativelyOnStatusCheck() {
        UUID settledTxId = UUID.randomUUID();
        ProviderExecutionResult dispatch1 = provider.processPayment(
                buildRequest(settledTxId, ProviderStatus.ACTIVE, SimulationScenario.TIMEOUT_THEN_SUCCESS));
        assertThat(dispatch1.outcome()).isEqualTo(ProviderOutcome.TIMEOUT);
        assertThat(dispatch1.providerReference()).isNull();

        ProviderExecutionResult verified1 = provider.checkTransactionStatus(new ProviderStatusCheckRequest(
                settledTxId, "FG-TXN-1", "UPI_SIM_A", ProviderStatus.ACTIVE, 100, null, "cid-1"));
        assertThat(verified1.outcome()).isEqualTo(ProviderOutcome.SUCCESS);
        assertThat(verified1.providerReference()).startsWith("SIM-");

        UUID failedTxId = UUID.randomUUID();
        ProviderExecutionResult dispatch2 = provider.processPayment(
                buildRequest(failedTxId, ProviderStatus.ACTIVE, SimulationScenario.TIMEOUT_THEN_FAILURE));
        assertThat(dispatch2.outcome()).isEqualTo(ProviderOutcome.TIMEOUT);

        ProviderExecutionResult verified2 = provider.checkTransactionStatus(new ProviderStatusCheckRequest(
                failedTxId, "FG-TXN-2", "UPI_SIM_A", ProviderStatus.ACTIVE, 100, null, "cid-2"));
        assertThat(verified2.outcome()).isEqualTo(ProviderOutcome.FAILURE);
    }

    @Test
    void autoScenarioRespectsConfiguredFailureAndTimeoutRates() {
        // failureRate=0.20, timeoutRate=0.10
        nextRoll.set(0.10);
        assertThat(provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.AUTO)).outcome())
                .isEqualTo(ProviderOutcome.FAILURE);

        nextRoll.set(0.25);
        assertThat(provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.AUTO)).outcome())
                .isEqualTo(ProviderOutcome.TIMEOUT);

        nextRoll.set(0.80);
        assertThat(provider.processPayment(
                buildRequest(UUID.randomUUID(), ProviderStatus.ACTIVE, SimulationScenario.AUTO)).outcome())
                .isEqualTo(ProviderOutcome.SUCCESS);
    }

    @Test
    void checkHealthReflectsActiveDegradedAndDisabledStates() {
        assertThat(provider.checkHealth("UPI_A", ProviderStatus.ACTIVE, true).operationalStatus())
                .isEqualTo("UP");
        assertThat(provider.checkHealth("UPI_A", ProviderStatus.DEGRADED, true).operationalStatus())
                .isEqualTo("DEGRADED");
        assertThat(provider.checkHealth("UPI_A", ProviderStatus.DISABLED, true).operationalStatus())
                .isEqualTo("DOWN");
        assertThat(provider.checkHealth("UPI_A", ProviderStatus.ACTIVE, false).operationalStatus())
                .isEqualTo("DOWN");
    }

    @Test
    void registryAllowsPluggingAdditionalSpecializedSimulatedProviders() {
        PaymentProvider specializedCardSim = new PaymentProvider() {
            @Override
            public String providerType() {
                return "SIMULATED_CARD_RAIL";
            }

            @Override
            public boolean supports(String providerCode) {
                return providerCode != null && providerCode.startsWith("CARD_");
            }

            @Override
            public ProviderExecutionResult processPayment(ProviderPaymentRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ProviderExecutionResult checkTransactionStatus(ProviderStatusCheckRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ProviderHealthCheckResult checkHealth(String code, ProviderStatus status, boolean active) {
                return new ProviderHealthCheckResult(code, providerType(), "UP", true, FIXED_NOW, "ok");
            }
        };

        PaymentProviderRegistry registry = new PaymentProviderRegistry(List.of(specializedCardSim, provider));
        assertThat(registry.resolve("CARD_SIM_01").providerType()).isEqualTo("SIMULATED_CARD_RAIL");
        assertThat(registry.resolve("UPI_SIM_01").providerType()).isEqualTo(SimulatedPaymentProvider.PROVIDER_TYPE);
    }

    private ProviderPaymentRequest buildRequest(
            UUID txId, ProviderStatus status, SimulationScenario scenario) {
        return new ProviderPaymentRequest(
                txId,
                "FG-TXN-SIM-" + txId.toString().substring(0, 6),
                "UPI_SIM_A",
                status,
                100,
                new BigDecimal("0.2000"),
                new BigDecimal("0.1000"),
                new BigDecimal("500.0000"),
                "INR",
                "alice@flowsim",
                "merchant@flowsim",
                "cid-sim-test",
                scenario);
    }
}
