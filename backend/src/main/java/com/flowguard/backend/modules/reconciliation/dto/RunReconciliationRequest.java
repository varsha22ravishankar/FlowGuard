package com.flowguard.backend.modules.reconciliation.dto;

import jakarta.validation.constraints.Size;
import java.time.Instant;

/**
 * Request payload for triggering a reconciliation run against one or all simulated
 * payment providers within an optional time window.
 */
public record RunReconciliationRequest(
        @Size(max = 50, message = "providerCode must not exceed 50 characters")
        String providerCode,

        Instant windowStart,

        Instant windowEnd,

        @Size(max = 100, message = "actor must not exceed 100 characters")
        String actor) {
}
