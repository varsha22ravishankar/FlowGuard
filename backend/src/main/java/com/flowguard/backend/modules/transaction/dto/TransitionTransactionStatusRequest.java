package com.flowguard.backend.modules.transaction.dto;

import com.flowguard.backend.common.enums.TransactionStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for transitioning an existing transaction to a valid next lifecycle state.
 */
public record TransitionTransactionStatusRequest(
        @NotNull(message = "targetStatus is required")
        TransactionStatus targetStatus,

        @Size(max = 500, message = "failureReason must not exceed 500 characters")
        String failureReason,

        @Size(max = 128, message = "providerTransactionRef must not exceed 128 characters")
        String providerTransactionRef,

        @Size(max = 100, message = "actor must not exceed 100 characters")
        String actor,

        @Size(max = 1000, message = "notes must not exceed 1000 characters")
        String notes) {
}
