package com.flowguard.backend.modules.reconciliation.entity;

import com.flowguard.backend.common.enums.DiscrepancyType;
import com.flowguard.backend.common.enums.ReconciliationStatus;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Tracks settlement discrepancies and authoritative resolution workflows discovered by
 * FlowGuard's Transaction Reconciliation Engine.
 */
@Entity
@Table(
        name = "reconciliation_records",
        indexes = {
            @Index(name = "idx_reconciliation_records_status_flagged", columnList = "status, flagged_at"),
            @Index(name = "idx_reconciliation_records_tx", columnList = "transaction_id"),
            @Index(name = "idx_reconciliation_records_resolved_by", columnList = "resolved_by_user_id"),
            @Index(name = "idx_reconciliation_records_report", columnList = "report_id"),
            @Index(name = "idx_reconciliation_records_type", columnList = "discrepancy_type, status")
        })
public class ReconciliationRecord extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "report_id",
            foreignKey = @ForeignKey(name = "fk_reconciliation_records_report"))
    private ReconciliationReport report;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "transaction_id",
            foreignKey = @ForeignKey(name = "fk_reconciliation_records_transaction"))
    private Transaction transaction;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "resolved_by_user_id",
            foreignKey = @ForeignKey(name = "fk_reconciliation_records_resolved_by"))
    private User resolvedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ReconciliationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "discrepancy_type", nullable = false, length = 40)
    private DiscrepancyType discrepancyType = DiscrepancyType.STATUS_MISMATCH;

    @Enumerated(EnumType.STRING)
    @Column(name = "expected_status", nullable = false, length = 40)
    private TransactionStatus expectedStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider_reported_status", length = 40)
    private TransactionStatus providerReportedStatus;

    @Column(name = "expected_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal expectedAmount;

    @Column(name = "provider_reported_amount", precision = 19, scale = 4)
    private BigDecimal providerReportedAmount;

    @Column(name = "expected_currency", length = 3)
    private String expectedCurrency;

    @Column(name = "provider_reported_currency", length = 3)
    private String providerReportedCurrency;

    @Column(name = "provider_code", length = 50)
    private String providerCode;

    @Column(name = "external_reference", length = 128)
    private String externalReference;

    @Column(name = "discrepancy_reason", nullable = false, length = 500)
    private String discrepancyReason;

    @Column(name = "resolution_notes", columnDefinition = "TEXT")
    private String resolutionNotes;

    @Column(name = "flagged_at", nullable = false)
    private Instant flaggedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected ReconciliationRecord() {
    }

    public ReconciliationRecord(
            Transaction transaction,
            ReconciliationStatus status,
            TransactionStatus expectedStatus,
            BigDecimal expectedAmount,
            String discrepancyReason,
            Instant flaggedAt) {
        this.transaction = transaction;
        this.status = status;
        this.expectedStatus = expectedStatus;
        this.expectedAmount = expectedAmount;
        this.discrepancyReason = discrepancyReason;
        this.flaggedAt = flaggedAt;
    }

    public UUID getId() {
        return id;
    }

    public ReconciliationReport getReport() {
        return report;
    }

    public void setReport(ReconciliationReport report) {
        this.report = report;
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public DiscrepancyType getDiscrepancyType() {
        return discrepancyType;
    }

    public void setDiscrepancyType(DiscrepancyType discrepancyType) {
        this.discrepancyType = discrepancyType;
    }

    public String getExpectedCurrency() {
        return expectedCurrency;
    }

    public void setExpectedCurrency(String expectedCurrency) {
        this.expectedCurrency = expectedCurrency;
    }

    public String getProviderReportedCurrency() {
        return providerReportedCurrency;
    }

    public void setProviderReportedCurrency(String providerReportedCurrency) {
        this.providerReportedCurrency = providerReportedCurrency;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getExternalReference() {
        return externalReference;
    }

    public void setExternalReference(String externalReference) {
        this.externalReference = externalReference;
    }

    public User getResolvedBy() {
        return resolvedBy;
    }

    public void setResolvedBy(User resolvedBy) {
        this.resolvedBy = resolvedBy;
    }

    public ReconciliationStatus getStatus() {
        return status;
    }

    public void setStatus(ReconciliationStatus status) {
        this.status = status;
    }

    public TransactionStatus getExpectedStatus() {
        return expectedStatus;
    }

    public TransactionStatus getProviderReportedStatus() {
        return providerReportedStatus;
    }

    public void setProviderReportedStatus(TransactionStatus providerReportedStatus) {
        this.providerReportedStatus = providerReportedStatus;
    }

    public BigDecimal getExpectedAmount() {
        return expectedAmount;
    }

    public BigDecimal getProviderReportedAmount() {
        return providerReportedAmount;
    }

    public void setProviderReportedAmount(BigDecimal providerReportedAmount) {
        this.providerReportedAmount = providerReportedAmount;
    }

    public String getDiscrepancyReason() {
        return discrepancyReason;
    }

    public String getResolutionNotes() {
        return resolutionNotes;
    }

    public void setResolutionNotes(String resolutionNotes) {
        this.resolutionNotes = resolutionNotes;
    }

    public Instant getFlaggedAt() {
        return flaggedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ReconciliationRecord other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
