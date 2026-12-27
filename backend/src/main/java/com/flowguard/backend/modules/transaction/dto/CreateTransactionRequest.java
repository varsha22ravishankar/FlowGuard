package com.flowguard.backend.modules.transaction.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Map;

/**
 * Validated request payload for initiating a new financial transaction in FlowGuard.
 */
public record CreateTransactionRequest(
        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", inclusive = true, message = "amount must be at least 0.01")
        @Digits(integer = 15, fraction = 4, message = "amount must have at most 15 integer digits and 4 decimal places")
        BigDecimal amount,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO-4217 code")
        String currency,

        @NotBlank(message = "providerCode is required")
        @Size(max = 50, message = "providerCode must not exceed 50 characters")
        String providerCode,

        @NotBlank(message = "payerIdentifier is required")
        @Size(max = 120, message = "payerIdentifier must not exceed 120 characters")
        String payerIdentifier,

        @NotBlank(message = "payeeIdentifier is required")
        @Size(max = 120, message = "payeeIdentifier must not exceed 120 characters")
        String payeeIdentifier,

        @Size(max = 20, message = "metadata cannot contain more than 20 entries")
        Map<String, Object> metadata) {
}
