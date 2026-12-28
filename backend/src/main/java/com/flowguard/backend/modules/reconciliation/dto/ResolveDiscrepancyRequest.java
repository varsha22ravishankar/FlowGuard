package com.flowguard.backend.modules.reconciliation.dto;

import com.flowguard.backend.common.enums.ReconciliationStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Operator request payload to resolve or escalate an open reconciliation discrepancy.
 */
public record ResolveDiscrepancyRequest(
        @NotNull(message = "resolutionStatus is required")
        ReconciliationStatus resolutionStatus,

        @NotBlank(message = "resolutionNotes is required")
        @Size(max = 1000, message = "resolutionNotes must not exceed 1000 characters")
        String resolutionNotes,

        @Size(max = 100, message = "actor must not exceed 100 characters")
        String actor) {
}
