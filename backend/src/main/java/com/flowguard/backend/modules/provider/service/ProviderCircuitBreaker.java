package com.flowguard.backend.modules.provider.service;

import com.flowguard.backend.common.enums.CircuitBreakerState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Thread-safe, per-provider three-state circuit breaker ({@code CLOSED}, {@code OPEN},
 * {@code HALF_OPEN}) backed by the application's injectable UTC {@link Clock}.
 *
 * <p>Prevents FlowGuard's recovery engine from hammering an unhealthy payment provider
 * during outages while allowing controlled half-open health probes once the cool-down
 * window elapses.</p>
 */
@Component
public class ProviderCircuitBreaker {

    private static final Logger log = LoggerFactory.getLogger(ProviderCircuitBreaker.class);

    private final Clock clock;
    private final int failureThreshold;
    private final Duration openDuration;
    private final Map<String, BreakerEntry> breakers = new ConcurrentHashMap<>();

    public ProviderCircuitBreaker(
            Clock clock,
            @Value("${flowguard.recovery.circuit-breaker.failure-threshold:3}") int failureThreshold,
            @Value("${flowguard.recovery.circuit-breaker.open-duration-seconds:30}") long openDurationSeconds) {
        this.clock = clock;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDuration = Duration.ofSeconds(Math.max(1L, openDurationSeconds));
    }

    public boolean isCallPermitted(String providerCode) {
        BreakerEntry entry = breakers.computeIfAbsent(providerCode, k -> new BreakerEntry());
        synchronized (entry) {
            Instant now = Instant.now(clock);
            if (entry.state == CircuitBreakerState.OPEN) {
                if (entry.openUntil != null && !now.isBefore(entry.openUntil)) {
                    entry.state = CircuitBreakerState.HALF_OPEN;
                    log.info("Circuit breaker for provider={} transitioned OPEN -> HALF_OPEN", providerCode);
                    return true;
                }
                return false;
            }
            return true;
        }
    }

    public void recordSuccess(String providerCode) {
        BreakerEntry entry = breakers.computeIfAbsent(providerCode, k -> new BreakerEntry());
        synchronized (entry) {
            CircuitBreakerState previous = entry.state;
            entry.state = CircuitBreakerState.CLOSED;
            entry.consecutiveFailures = 0;
            entry.openUntil = null;
            if (previous != CircuitBreakerState.CLOSED) {
                log.info("Circuit breaker for provider={} transitioned {} -> CLOSED", providerCode, previous);
            }
        }
    }

    public void recordFailure(String providerCode) {
        BreakerEntry entry = breakers.computeIfAbsent(providerCode, k -> new BreakerEntry());
        synchronized (entry) {
            Instant now = Instant.now(clock);
            entry.consecutiveFailures++;
            entry.lastFailureAt = now;
            if (entry.state == CircuitBreakerState.HALF_OPEN || entry.consecutiveFailures >= failureThreshold) {
                entry.state = CircuitBreakerState.OPEN;
                entry.openUntil = now.plus(openDuration);
                log.warn(
                        "Circuit breaker OPENED for provider={} after {} consecutive failure(s); openUntil={}",
                        providerCode,
                        entry.consecutiveFailures,
                        entry.openUntil);
            }
        }
    }

    public CircuitBreakerSnapshot getSnapshot(String providerCode) {
        BreakerEntry entry = breakers.get(providerCode);
        if (entry == null) {
            return new CircuitBreakerSnapshot(providerCode, CircuitBreakerState.CLOSED, 0, null, null);
        }
        synchronized (entry) {
            Instant now = Instant.now(clock);
            CircuitBreakerState effectiveState = entry.state;
            if (effectiveState == CircuitBreakerState.OPEN
                    && entry.openUntil != null
                    && !now.isBefore(entry.openUntil)) {
                effectiveState = CircuitBreakerState.HALF_OPEN;
            }
            return new CircuitBreakerSnapshot(
                    providerCode,
                    effectiveState,
                    entry.consecutiveFailures,
                    entry.lastFailureAt,
                    effectiveState == CircuitBreakerState.OPEN ? entry.openUntil : null);
        }
    }

    public List<CircuitBreakerSnapshot> getAllSnapshots() {
        return breakers.keySet().stream()
                .sorted(Comparator.naturalOrder())
                .map(this::getSnapshot)
                .toList();
    }

    public CircuitBreakerSnapshot reset(String providerCode) {
        BreakerEntry entry = breakers.computeIfAbsent(providerCode, k -> new BreakerEntry());
        synchronized (entry) {
            entry.state = CircuitBreakerState.CLOSED;
            entry.consecutiveFailures = 0;
            entry.openUntil = null;
            entry.lastFailureAt = null;
            return new CircuitBreakerSnapshot(providerCode, CircuitBreakerState.CLOSED, 0, null, null);
        }
    }

    public void resetAll() {
        breakers.clear();
    }

    private static final class BreakerEntry {
        CircuitBreakerState state = CircuitBreakerState.CLOSED;
        int consecutiveFailures = 0;
        Instant lastFailureAt;
        Instant openUntil;
    }

    public record CircuitBreakerSnapshot(
            String providerCode,
            CircuitBreakerState state,
            int consecutiveFailures,
            Instant lastFailureAt,
            Instant openUntil) {
    }
}
