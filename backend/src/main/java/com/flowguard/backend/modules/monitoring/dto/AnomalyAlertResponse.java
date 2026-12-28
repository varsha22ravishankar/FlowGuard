package com.flowguard.backend.modules.monitoring.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.modules.monitoring.entity.AnomalyAlert;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnomalyAlertResponse(
        UUID id,
        UUID transactionId,
        String transactionReferenceCode,
        String providerCode,
        String alertType,
        AnomalySeverity severity,
        AnomalyAlertStatus status,
        BigDecimal anomalyScore,
        String summary,
        String metadata,
        Instant detectedAt,
        Instant resolvedAt,
        Instant createdAt) {

    public static AnomalyAlertResponse fromEntity(AnomalyAlert entity) {
        return new AnomalyAlertResponse(
                entity.getId(),
                entity.getTransaction() != null ? entity.getTransaction().getId() : null,
                entity.getTransaction() != null ? entity.getTransaction().getReferenceCode() : null,
                entity.getPaymentProvider() != null ? entity.getPaymentProvider().getCode() : null,
                entity.getAlertType(),
                entity.getSeverity(),
                entity.getStatus(),
                entity.getAnomalyScore(),
                entity.getSummary(),
                entity.getMetadata(),
                entity.getDetectedAt(),
                entity.getResolvedAt(),
                entity.getCreatedAt());
    }
}
