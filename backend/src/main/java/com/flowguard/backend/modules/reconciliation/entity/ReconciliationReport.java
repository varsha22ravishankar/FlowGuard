package com.flowguard.backend.modules.reconciliation.entity;

import com.flowguard.backend.common.enums.ReconciliationReportStatus;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Persisted summary report for each reconciliation run comparing internal FlowGuard
 * transactions against simulated payment-provider settlement records.
 */
@Entity
@Table(
        name = "reconciliation_reports",
        indexes = {
            @Index(name = "idx_reconciliation_reports_exec", columnList = "executed_at"),
            @Index(name = "idx_reconciliation_reports_provider", columnList = "provider_code, executed_at")
        })
public class ReconciliationReport extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "provider_code", length = 50)
    private String providerCode;

    @Column(name = "window_start")
    private Instant windowStart;

    @Column(name = "window_end")
    private Instant windowEnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ReconciliationReportStatus status;

    @Column(name = "total_internal_records", nullable = false)
    private int totalInternalRecords;

    @Column(name = "total_provider_records", nullable = false)
    private int totalProviderRecords;

    @Column(name = "matched_count", nullable = false)
    private int matchedCount;

    @Column(name = "discrepancy_count", nullable = false)
    private int discrepancyCount;

    @Column(name = "missing_in_provider_count", nullable = false)
    private int missingInProviderCount;

    @Column(name = "missing_internally_count", nullable = false)
    private int missingInternallyCount;

    @Column(name = "amount_mismatch_count", nullable = false)
    private int amountMismatchCount;

    @Column(name = "currency_mismatch_count", nullable = false)
    private int currencyMismatchCount;

    @Column(name = "status_mismatch_count", nullable = false)
    private int statusMismatchCount;

    @Column(name = "total_internal_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalInternalAmount;

    @Column(name = "total_provider_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalProviderAmount;

    @Column(name = "total_discrepancy_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalDiscrepancyAmount;

    @Column(name = "triggered_by", nullable = false, length = 100)
    private String triggeredBy;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "executed_at", nullable = false)
    private Instant executedAt;

    protected ReconciliationReport() {
    }

    public ReconciliationReport(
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
            Instant executedAt) {
        this.providerCode = providerCode;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.status = status;
        this.totalInternalRecords = totalInternalRecords;
        this.totalProviderRecords = totalProviderRecords;
        this.matchedCount = matchedCount;
        this.discrepancyCount = discrepancyCount;
        this.missingInProviderCount = missingInProviderCount;
        this.missingInternallyCount = missingInternallyCount;
        this.amountMismatchCount = amountMismatchCount;
        this.currencyMismatchCount = currencyMismatchCount;
        this.statusMismatchCount = statusMismatchCount;
        this.totalInternalAmount = totalInternalAmount;
        this.totalProviderAmount = totalProviderAmount;
        this.totalDiscrepancyAmount = totalDiscrepancyAmount;
        this.triggeredBy = triggeredBy;
        this.correlationId = correlationId;
        this.executedAt = executedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public Instant getWindowStart() {
        return windowStart;
    }

    public Instant getWindowEnd() {
        return windowEnd;
    }

    public ReconciliationReportStatus getStatus() {
        return status;
    }

    public int getTotalInternalRecords() {
        return totalInternalRecords;
    }

    public int getTotalProviderRecords() {
        return totalProviderRecords;
    }

    public int getMatchedCount() {
        return matchedCount;
    }

    public int getDiscrepancyCount() {
        return discrepancyCount;
    }

    public int getMissingInProviderCount() {
        return missingInProviderCount;
    }

    public int getMissingInternallyCount() {
        return missingInternallyCount;
    }

    public int getAmountMismatchCount() {
        return amountMismatchCount;
    }

    public int getCurrencyMismatchCount() {
        return currencyMismatchCount;
    }

    public int getStatusMismatchCount() {
        return statusMismatchCount;
    }

    public BigDecimal getTotalInternalAmount() {
        return totalInternalAmount;
    }

    public BigDecimal getTotalProviderAmount() {
        return totalProviderAmount;
    }

    public BigDecimal getTotalDiscrepancyAmount() {
        return totalDiscrepancyAmount;
    }

    public String getTriggeredBy() {
        return triggeredBy;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ReconciliationReport other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
