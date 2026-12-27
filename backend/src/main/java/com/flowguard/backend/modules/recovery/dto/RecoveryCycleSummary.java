package com.flowguard.backend.modules.recovery.dto;

import java.time.Instant;
import java.util.List;

/**
 * Summary returned after executing a scheduled or manually triggered recovery cycle.
 */
public record RecoveryCycleSummary(
        Instant executedAt,
        int uncertainChecked,
        int uncertainResolved,
        int retriesExecuted,
        int retriesSucceeded,
        int retriesDeferred,
        int deadLettered,
        List<RecoveryActionResult> actions) {
}
