package com.flowguard.backend.modules.transaction.entity;

import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.exception.InvalidStateTransitionException;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Core financial transaction aggregate root storing monetary amount, validated lifecycle
 * status, provider linkage, correlation ID, retry counter, and optimistic lock version.
 */
@Entity
@Table(
        name = "transactions",
        uniqueConstraints = {
            @UniqueConstraint(name = "uq_transactions_reference_code", columnNames = "reference_code"),
            @UniqueConstraint(name = "uq_transactions_idempotency_key", columnNames = "idempotency_key")
        },
        indexes = {
            @Index(name = "idx_transactions_status_created_at", columnList = "status, created_at"),
            @Index(name = "idx_transactions_provider_status", columnList = "payment_provider_id, status"),
            @Index(name = "idx_transactions_correlation_id", columnList = "correlation_id"),
            @Index(name = "idx_transactions_initiated_by", columnList = "initiated_by_user_id")
        })
public class Transaction extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "reference_code", nullable = false, length = 64)
    private String referenceCode;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "payment_provider_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_transactions_provider"))
    private PaymentProvider paymentProvider;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "initiated_by_user_id",
            foreignKey = @ForeignKey(name = "fk_transactions_initiated_by"))
    private User initiatedBy;

    @Column(name = "payer_identifier", nullable = false, length = 120)
    private String payerIdentifier;

    @Column(name = "payee_identifier", nullable = false, length = 120)
    private String payeeIdentifier;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 40)
    private TransactionStatus status;

    @Column(name = "provider_transaction_ref", length = 128)
    private String providerTransactionRef;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "failure_reason", length = 500)
    private String failureReason;

    @Column(name = "metadata", columnDefinition = "TEXT")
    private String metadata;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected Transaction() {
    }

    public Transaction(
            String referenceCode,
            String idempotencyKey,
            PaymentProvider paymentProvider,
            User initiatedBy,
            String payerIdentifier,
            String payeeIdentifier,
            BigDecimal amount,
            String currency,
            TransactionStatus status,
            String correlationId) {
        this.referenceCode = referenceCode;
        this.idempotencyKey = idempotencyKey;
        this.paymentProvider = paymentProvider;
        this.initiatedBy = initiatedBy;
        this.payerIdentifier = payerIdentifier;
        this.payeeIdentifier = payeeIdentifier;
        this.amount = amount;
        this.currency = currency;
        this.status = status;
        this.correlationId = correlationId;
        this.retryCount = 0;
    }

    public UUID getId() {
        return id;
    }

    public String getReferenceCode() {
        return referenceCode;
    }

    public void setReferenceCode(String referenceCode) {
        this.referenceCode = referenceCode;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public PaymentProvider getPaymentProvider() {
        return paymentProvider;
    }

    public void setPaymentProvider(PaymentProvider paymentProvider) {
        this.paymentProvider = paymentProvider;
    }

    public User getInitiatedBy() {
        return initiatedBy;
    }

    public void setInitiatedBy(User initiatedBy) {
        this.initiatedBy = initiatedBy;
    }

    public String getPayerIdentifier() {
        return payerIdentifier;
    }

    public void setPayerIdentifier(String payerIdentifier) {
        this.payerIdentifier = payerIdentifier;
    }

    public String getPayeeIdentifier() {
        return payeeIdentifier;
    }

    public void setPayeeIdentifier(String payeeIdentifier) {
        this.payeeIdentifier = payeeIdentifier;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public TransactionStatus getStatus() {
        return status;
    }

    public void setStatus(TransactionStatus status) {
        this.status = status;
    }

    public String getProviderTransactionRef() {
        return providerTransactionRef;
    }

    public void setProviderTransactionRef(String providerTransactionRef) {
        this.providerTransactionRef = providerTransactionRef;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String metadata) {
        this.metadata = metadata;
    }

    /**
     * Enforces the validated {@link TransactionStatus} state machine before mutating
     * lifecycle status and related audit fields.
     */
    public void transitionTo(
            TransactionStatus targetStatus,
            Instant transitionedAt,
            String failureReason,
            String providerTransactionRef) {
        if (targetStatus == null || !this.status.canTransitionTo(targetStatus)) {
            throw new InvalidStateTransitionException(this.status, targetStatus);
        }

        TransactionStatus previousStatus = this.status;
        this.status = targetStatus;

        if (providerTransactionRef != null && !providerTransactionRef.isBlank()) {
            this.providerTransactionRef = providerTransactionRef;
        }

        if (targetStatus == TransactionStatus.SUCCESS) {
            this.completedAt = transitionedAt;
            this.failureReason = null;
        } else if (targetStatus == TransactionStatus.FAILED) {
            this.failureReason = failureReason;
        } else if (previousStatus == TransactionStatus.FAILED && targetStatus == TransactionStatus.PROCESSING) {
            this.retryCount = this.retryCount + 1;
            this.failureReason = null;
        }
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Transaction other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
