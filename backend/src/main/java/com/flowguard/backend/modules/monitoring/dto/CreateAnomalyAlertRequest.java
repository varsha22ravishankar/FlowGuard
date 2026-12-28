package com.flowguard.backend.modules.monitoring.dto;

import com.flowguard.backend.common.enums.AnomalySeverity;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record CreateAnomalyAlertRequest(
        UUID transactionId,
        @Size(max = 50) String providerCode,
        @NotBlank @Size(max = 64) String alertType,
        @NotNull AnomalySeverity severity,
        @NotNull @DecimalMin("0.0000") @DecimalMax("1.0000") BigDecimal anomalyScore,
        @NotBlank @Size(max = 500) String summary,
        String metadata) {
}
