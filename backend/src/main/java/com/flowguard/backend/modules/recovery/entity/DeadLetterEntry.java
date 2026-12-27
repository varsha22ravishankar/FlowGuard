package com.flowguard.backend.modules.recovery.entity;

import com.flowguard.backend.common.enums.DeadLetterStatus;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Dead Letter Queue (DLQ) record capturing transactions that exhausted their controlled
 * retry budget or hit unrecoverable conditions and require operator investigation.
 */
@Entity
@Table(
        name = "dead_letter_entries",
        uniqueConstraints = {
            @UniqueConstraint(name = "uq_dead_letter_entries_tx_id", columnNames = "transaction_id")
        },
        indexes = {
            @Index(name = "idx_dead_letter_status_at", columnList = "status, dead_lettered_at"),
            @Index(name = "idx_dead_letter_provider", columnList = "payment_provider_id, status")
        })
public class DeadLetterEntry extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "transaction_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_dead_letter_entries_tx"))
    private Transaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "payment_provider_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_dead_letter_entries_provider"))
    private PaymentProvider paymentProvider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private DeadLetterStatus status;

    @Column(name = "failure_category", nullable = false, length = 64)
    private String failureCategory;

    @Column(name = "total_attempts", nullable = false)
    private int totalAttempts;

    @Column(name = "last_error_code", length = 64)
    private String lastErrorCode;

    @Column(name = "last_error_message", length = 500)
    private String lastErrorMessage;

    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    @Column(name = "dead_lettered_at", nullable = false)
    private Instant deadLetteredAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_notes", columnDefinition = "TEXT")
    private String resolutionNotes;

    protected DeadLetterEntry() {
    }

    public DeadLetterEntry(
            Transaction transaction,
            PaymentProvider paymentProvider,
            String failureCategory,
            int totalAttempts,
            String lastErrorCode,
            String lastErrorMessage,
            String payload,
            Instant deadLetteredAt) {
        this.transaction = transaction;
        this.paymentProvider = paymentProvider;
        this.status = DeadLetterStatus.OPEN;
        this.failureCategory = failureCategory;
        this.totalAttempts = totalAttempts;
        this.lastErrorCode = lastErrorCode;
        this.lastErrorMessage = lastErrorMessage;
        this.payload = payload;
        this.deadLetteredAt = deadLetteredAt;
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

    public DeadLetterStatus getStatus() {
        return status;
    }

    public void setStatus(DeadLetterStatus status) {
        this.status = status;
    }

    public String getFailureCategory() {
        return failureCategory;
    }

    public int getTotalAttempts() {
        return totalAttempts;
    }

    public String getLastErrorCode() {
        return lastErrorCode;
    }

    public String getLastErrorMessage() {
        return lastErrorMessage;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getDeadLetteredAt() {
        return deadLetteredAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(Instant resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public String getResolutionNotes() {
        return resolutionNotes;
    }

    public void setResolutionNotes(String resolutionNotes) {
        this.resolutionNotes = resolutionNotes;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DeadLetterEntry other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
