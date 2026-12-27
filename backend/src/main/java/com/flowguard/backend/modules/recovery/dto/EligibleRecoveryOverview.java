package com.flowguard.backend.modules.recovery.dto;

import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import java.util.List;

/**
 * Overview of transactions currently eligible for controlled recovery or outcome verification.
 */
public record EligibleRecoveryOverview(
        List<TransactionResponse> retryEligibleFailed,
        List<TransactionResponse> uncertainRequiringVerification,
        int openDeadLetterCount) {
}
