package com.flowguard.backend.modules.recovery;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowguard.backend.common.enums.CircuitBreakerState;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker;
import com.flowguard.backend.modules.recovery.policy.ExponentialBackoffPolicy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RecoveryPolicyAndCircuitBreakerTest {

    @Test
    void exponentialBackoffPolicyScalesCapsAndRespectsProviderRetryLimit() {
        ExponentialBackoffPolicy policy = new ExponentialBackoffPolicy(3, 1000L, 2.0, 5000L);

        assertThat(policy.computeDelayMs(1)).isEqualTo(1000L);
        assertThat(policy.computeDelayMs(2)).isEqualTo(2000L);
        assertThat(policy.computeDelayMs(3)).isEqualTo(4000L);
        assertThat(policy.computeDelayMs(4)).isEqualTo(5000L); // capped at maxBackoffMs
        assertThat(policy.computeDelayMs(10)).isEqualTo(5000L);

        assertThat(policy.effectiveMaxRetries(5)).isEqualTo(3);
        assertThat(policy.effectiveMaxRetries(2)).isEqualTo(2);
        assertThat(policy.effectiveMaxRetries(0)).isEqualTo(0);
    }

    @Test
    void circuitBreakerTransitionsClosedOpenHalfOpenAndClosed() {
        Instant t0 = Instant.parse("2026-12-27T18:00:00Z");
        AtomicReference<Instant> currentInstant = new AtomicReference<>(t0);
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };

        ProviderCircuitBreaker breaker = new ProviderCircuitBreaker(mutableClock, 3, 30L);

        assertThat(breaker.isCallPermitted("UPI_CB")).isTrue();
        assertThat(breaker.getSnapshot("UPI_CB").state()).isEqualTo(CircuitBreakerState.CLOSED);

        breaker.recordFailure("UPI_CB");
        breaker.recordFailure("UPI_CB");
        assertThat(breaker.isCallPermitted("UPI_CB")).isTrue();

        // 3rd consecutive failure opens the circuit for 30s
        breaker.recordFailure("UPI_CB");
        assertThat(breaker.getSnapshot("UPI_CB").state()).isEqualTo(CircuitBreakerState.OPEN);
        assertThat(breaker.isCallPermitted("UPI_CB")).isFalse();

        // Advance 29s -> still OPEN
        currentInstant.set(t0.plusSeconds(29));
        assertThat(breaker.isCallPermitted("UPI_CB")).isFalse();

        // Advance 30s -> transitions to HALF_OPEN allowing health probe
        currentInstant.set(t0.plusSeconds(30));
        assertThat(breaker.isCallPermitted("UPI_CB")).isTrue();
        assertThat(breaker.getSnapshot("UPI_CB").state()).isEqualTo(CircuitBreakerState.HALF_OPEN);

        // Failed probe in HALF_OPEN immediately re-opens circuit
        breaker.recordFailure("UPI_CB");
        assertThat(breaker.getSnapshot("UPI_CB").state()).isEqualTo(CircuitBreakerState.OPEN);
        assertThat(breaker.isCallPermitted("UPI_CB")).isFalse();

        // Advance another 30s -> HALF_OPEN -> successful probe closes circuit
        currentInstant.set(t0.plusSeconds(60));
        assertThat(breaker.isCallPermitted("UPI_CB")).isTrue();
        breaker.recordSuccess("UPI_CB");
        assertThat(breaker.getSnapshot("UPI_CB").state()).isEqualTo(CircuitBreakerState.CLOSED);
        assertThat(breaker.getSnapshot("UPI_CB").consecutiveFailures()).isZero();
    }
}
