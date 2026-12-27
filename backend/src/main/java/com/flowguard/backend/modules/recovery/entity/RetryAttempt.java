package com.flowguard.backend.modules.recovery.entity;

import com.flowguard.backend.common.enums.RetryStatus;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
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
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Tracks each scheduled or executed exponential-backoff retry attempt for a
 * recoverable failed transaction.
 */
@Entity
@Table(
        name = "retry_attempts",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_retry_attempts_tx_attempt",
                    columnNames = {"transaction_id", "attempt_number"})
        },
        indexes = {
            @Index(name = "idx_retry_attempts_status_scheduled", columnList = "status, scheduled_at")
        })
public class RetryAttempt extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "transaction_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_retry_attempts_transaction"))
    private Transaction transaction;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private RetryStatus status;

    @Column(name = "backoff_delay_ms", nullable = false)
    private long backoffDelayMs;

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;

    @Column(name = "executed_at")
    private Instant executedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    protected RetryAttempt() {
    }

    public RetryAttempt(
            Transaction transaction,
            int attemptNumber,
            RetryStatus status,
            long backoffDelayMs,
            Instant scheduledAt) {
        this.transaction = transaction;
        this.attemptNumber = attemptNumber;
        this.status = status;
        this.backoffDelayMs = backoffDelayMs;
        this.scheduledAt = scheduledAt;
    }

    public UUID getId() {
        return id;
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public RetryStatus getStatus() {
        return status;
    }

    public void setStatus(RetryStatus status) {
        this.status = status;
    }

    public long getBackoffDelayMs() {
        return backoffDelayMs;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public void setScheduledAt(Instant scheduledAt) {
        this.scheduledAt = scheduledAt;
    }

    public Instant getExecutedAt() {
        return executedAt;
    }

    public void setExecutedAt(Instant executedAt) {
        this.executedAt = executedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RetryAttempt other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
