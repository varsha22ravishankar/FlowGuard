package com.flowguard.backend.modules.recovery.policy;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Computes bounded exponential-backoff retry delays and enforces configured retry limits.
 *
 * <p>Delay formula: {@code min(maxBackoffMs, round(initialBackoffMs * multiplier^(attempt - 1)))}.</p>
 */
@Component
public class ExponentialBackoffPolicy {

    private final int globalMaxRetryAttempts;
    private final long initialBackoffMs;
    private final double backoffMultiplier;
    private final long maxBackoffMs;

    public ExponentialBackoffPolicy(
            @Value("${flowguard.recovery.max-retry-attempts:3}") int globalMaxRetryAttempts,
            @Value("${flowguard.recovery.initial-backoff-ms:1000}") long initialBackoffMs,
            @Value("${flowguard.recovery.backoff-multiplier:2.0}") double backoffMultiplier,
            @Value("${flowguard.recovery.max-backoff-ms:60000}") long maxBackoffMs) {
        this.globalMaxRetryAttempts = Math.max(0, globalMaxRetryAttempts);
        this.initialBackoffMs = Math.max(0L, initialBackoffMs);
        this.backoffMultiplier = Math.max(1.0, backoffMultiplier);
        this.maxBackoffMs = Math.max(this.initialBackoffMs, maxBackoffMs);
    }

    public int effectiveMaxRetries(int providerMaxRetryAttempts) {
        return Math.min(globalMaxRetryAttempts, Math.max(0, providerMaxRetryAttempts));
    }

    public long computeDelayMs(int attemptNumber) {
        if (attemptNumber <= 1) {
            return initialBackoffMs;
        }
        double scaled = initialBackoffMs * Math.pow(backoffMultiplier, attemptNumber - 1);
        if (Double.isInfinite(scaled) || scaled >= maxBackoffMs) {
            return maxBackoffMs;
        }
        return Math.max(initialBackoffMs, Math.round(scaled));
    }

    public int getGlobalMaxRetryAttempts() {
        return globalMaxRetryAttempts;
    }
}
