package com.flowguard.backend.modules.recovery.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.TransactionStatus;
import java.time.Instant;
import java.util.UUID;

/**
 * Result of running a single-transaction recovery operation (verification, retry
 * scheduling, retry execution, deferral due to provider outage/circuit open, or DLQ routing).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RecoveryActionResult(
        UUID transactionId,
        String referenceCode,
        String outcome,
        TransactionStatus transactionStatus,
        Integer attemptNumber,
        Long backoffDelayMs,
        Instant nextScheduledAt,
        UUID deadLetterId,
        String details) {
}
