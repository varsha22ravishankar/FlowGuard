package com.flowguard.backend.modules.reconciliation.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * External DTO representing an individual reconciliation discrepancy record.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReconciliationDiscrepancyResponse(
        UUID id,
        UUID reportId,
        UUID transactionId,
        String transactionReferenceCode,
        String providerCode,
        String externalReference,
        ReconciliationStatus status,
        DiscrepancyType discrepancyType,
        TransactionStatus expectedStatus,
        TransactionStatus providerReportedStatus,
        BigDecimal expectedAmount,
        BigDecimal providerReportedAmount,
        String expectedCurrency,
        String providerReportedCurrency,
        String discrepancyReason,
        String resolutionNotes,
        Instant flaggedAt,
        Instant resolvedAt,
        Instant createdAt) {

    public static ReconciliationDiscrepancyResponse fromEntity(ReconciliationRecord entity) {
        return new ReconciliationDiscrepancyResponse(
                entity.getId(),
                entity.getReport() != null ? entity.getReport().getId() : null,
                entity.getTransaction() != null ? entity.getTransaction().getId() : null,
                entity.getTransaction() != null ? entity.getTransaction().getReferenceCode() : null,
                entity.getProviderCode(),
                entity.getExternalReference(),
                entity.getStatus(),
                entity.getDiscrepancyType(),
                entity.getExpectedStatus(),
                entity.getProviderReportedStatus(),
                entity.getExpectedAmount(),
                entity.getProviderReportedAmount(),
                entity.getExpectedCurrency(),
                entity.getProviderReportedCurrency(),
                entity.getDiscrepancyReason(),
                entity.getResolutionNotes(),
                entity.getFlaggedAt(),
                entity.getResolvedAt(),
                entity.getCreatedAt());
    }
}
