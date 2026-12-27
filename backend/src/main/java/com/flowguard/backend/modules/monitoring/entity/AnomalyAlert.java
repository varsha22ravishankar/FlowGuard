package com.flowguard.backend.modules.monitoring.entity;

import com.flowguard.backend.common.enums.AnomalyAlertStatus;
import com.flowguard.backend.common.enums.AnomalySeverity;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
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
 * Stores operational or ML-detected anomaly alerts associated with a transaction,
 * a payment provider, or platform-wide behavior.
 */
@Entity
@Table(
        name = "anomaly_alerts",
        indexes = {
            @Index(name = "idx_anomaly_alerts_status_severity", columnList = "status, severity, detected_at"),
            @Index(name = "idx_anomaly_alerts_tx", columnList = "transaction_id"),
            @Index(name = "idx_anomaly_alerts_provider", columnList = "payment_provider_id")
        })
public class AnomalyAlert extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "transaction_id",
            foreignKey = @ForeignKey(name = "fk_anomaly_alerts_transaction"))
    private Transaction transaction;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "payment_provider_id",
            foreignKey = @ForeignKey(name = "fk_anomaly_alerts_provider"))
    private PaymentProvider paymentProvider;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "acknowledged_by_user_id",
            foreignKey = @ForeignKey(name = "fk_anomaly_alerts_ack_by"))
    private User acknowledgedBy;

    @Column(name = "alert_type", nullable = false, length = 64)
    private String alertType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 24)
    private AnomalySeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private AnomalyAlertStatus status;

    @Column(name = "anomaly_score", nullable = false, precision = 6, scale = 4)
    private BigDecimal anomalyScore;

    @Column(name = "summary", nullable = false, length = 500)
    private String summary;

    @Column(name = "metadata", columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected AnomalyAlert() {
    }

    public AnomalyAlert(
            Transaction transaction,
            PaymentProvider paymentProvider,
            String alertType,
            AnomalySeverity severity,
            AnomalyAlertStatus status,
            BigDecimal anomalyScore,
            String summary,
            String metadata,
            Instant detectedAt) {
        this.transaction = transaction;
        this.paymentProvider = paymentProvider;
        this.alertType = alertType;
        this.severity = severity;
        this.status = status;
        this.anomalyScore = anomalyScore;
        this.summary = summary;
        this.metadata = metadata;
        this.detectedAt = detectedAt;
    }

    public UUID getId() {
        return id;
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public PaymentProvider getPaymentProvider() {
        return paymentProvider;
    }

    public User getAcknowledgedBy() {
        return acknowledgedBy;
    }

    public void setAcknowledgedBy(User acknowledgedBy) {
        this.acknowledgedBy = acknowledgedBy;
    }

    public String getAlertType() {
        return alertType;
    }

    public AnomalySeverity getSeverity() {
        return severity;
    }

    public void setSeverity(AnomalySeverity severity) {
        this.severity = severity;
    }

    public AnomalyAlertStatus getStatus() {
        return status;
    }

    public void setStatus(AnomalyAlertStatus status) {
        this.status = status;
    }

    public BigDecimal getAnomalyScore() {
        return anomalyScore;
    }

    public String getSummary() {
        return summary;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    public Instant getDetectedAt() {
        return detectedAt;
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
        if (!(o instanceof AnomalyAlert other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
