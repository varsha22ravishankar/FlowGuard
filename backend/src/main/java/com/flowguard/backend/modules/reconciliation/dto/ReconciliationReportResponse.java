package com.flowguard.backend.modules.reconciliation.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.flowguard.backend.common.enums.ReconciliationReportStatus;
import com.flowguard.backend.modules.reconciliation.entity.ReconciliationReport;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * External DTO representing a reconciliation report, optionally including its full
 * list of discrepancy records.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReconciliationReportResponse(
        UUID id,
        String providerCode,
        Instant windowStart,
        Instant windowEnd,
        ReconciliationReportStatus status,
        int totalInternalRecords,
        int totalProviderRecords,
        int matchedCount,
        int discrepancyCount,
        int missingInProviderCount,
        int missingInternallyCount,
        int amountMismatchCount,
        int currencyMismatchCount,
        int statusMismatchCount,
        BigDecimal totalInternalAmount,
        BigDecimal totalProviderAmount,
        BigDecimal totalDiscrepancyAmount,
        String triggeredBy,
        String correlationId,
        Instant executedAt,
        List<ReconciliationDiscrepancyResponse> discrepancies) {

    public static ReconciliationReportResponse summary(ReconciliationReport report) {
        return fromEntity(report, null);
    }

    public static ReconciliationReportResponse detailed(
            ReconciliationReport report, List<ReconciliationDiscrepancyResponse> discrepancies) {
        return fromEntity(report, discrepancies);
    }

    private static ReconciliationReportResponse fromEntity(
            ReconciliationReport report, List<ReconciliationDiscrepancyResponse> discrepancies) {
        return new ReconciliationReportResponse(
                report.getId(),
                report.getProviderCode(),
                report.getWindowStart(),
                report.getWindowEnd(),
                report.getStatus(),
                report.getTotalInternalRecords(),
                report.getTotalProviderRecords(),
                report.getMatchedCount(),
                report.getDiscrepancyCount(),
                report.getMissingInProviderCount(),
                report.getMissingInternallyCount(),
                report.getAmountMismatchCount(),
                report.getCurrencyMismatchCount(),
                report.getStatusMismatchCount(),
                report.getTotalInternalAmount(),
                report.getTotalProviderAmount(),
                report.getTotalDiscrepancyAmount(),
                report.getTriggeredBy(),
                report.getCorrelationId(),
                report.getExecutedAt(),
                discrepancies);
    }
}
