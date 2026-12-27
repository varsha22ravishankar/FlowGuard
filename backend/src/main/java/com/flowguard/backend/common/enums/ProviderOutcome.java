package com.flowguard.backend.common.enums;

/**
 * Outcomes returned by simulated payment providers.
 *
 * <p>{@link #TIMEOUT} and {@link #PENDING} are treated as ambiguous outcomes because
 * the provider may have processed the payment even though confirmation was not received.
 * Ambiguous outcomes must never be blindly retried.</p>
 */
public enum ProviderOutcome {
    SUCCESS,
    FAILURE,
    TIMEOUT,
    PENDING;

    public boolean isAmbiguous() {
        return this == TIMEOUT || this == PENDING;
    }
}
