package com.flowguard.backend.modules.recovery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Operator request payload for resolving a Dead Letter Queue entry.
 */
public record ResolveDeadLetterRequest(
        @NotBlank(message = "resolutionNotes is required")
        @Size(max = 1000, message = "resolutionNotes must not exceed 1000 characters")
        String resolutionNotes,

        @Size(max = 100, message = "actor must not exceed 100 characters")
        String actor) {
}
