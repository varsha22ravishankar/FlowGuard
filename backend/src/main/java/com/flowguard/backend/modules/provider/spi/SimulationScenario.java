package com.flowguard.backend.modules.provider.spi;

import java.util.Locale;

/**
 * Controlled simulation modes for testing and demonstrating FlowGuard's reliability
 * behaviors without touching real banking infrastructure.
 */
public enum SimulationScenario {
    /** Evaluate outcome from the provider's configured failure/timeout rates and status. */
    AUTO,
    /** Immediate confirmed settlement. */
    SUCCESS,
    /** Immediate confirmed provider failure. */
    FAILURE,
    /** Gateway timeout where downstream outcome remains unknown until reconciled. */
    TIMEOUT,
    /** Asynchronous pending acceptance requiring later status verification. */
    PENDING,
    /** Initial dispatch times out, but the provider actually settled the payment internally. */
    TIMEOUT_THEN_SUCCESS,
    /** Initial dispatch times out, and the provider rejected the payment internally. */
    TIMEOUT_THEN_FAILURE,
    /** Initial dispatch returns PENDING, then status check confirms settlement. */
    PENDING_THEN_SUCCESS,
    /** Initial dispatch returns PENDING, then status check confirms failure. */
    PENDING_THEN_FAILURE;

    public static SimulationScenario parseOrAuto(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        return SimulationScenario.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}
