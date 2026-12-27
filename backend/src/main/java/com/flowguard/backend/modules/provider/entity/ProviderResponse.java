package com.flowguard.backend.modules.provider.entity;

import com.flowguard.backend.common.enums.ProviderOperationType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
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
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Records raw and normalized telemetry returned by a payment provider during an initial
 * dispatch, recovery retry, or reconciliation query.
 */
@Entity
@Table(
        name = "provider_responses",
        indexes = {
            @Index(name = "idx_provider_responses_tx_received", columnList = "transaction_id, received_at"),
            @Index(
                    name = "idx_provider_responses_provider_outcome",
                    columnList = "payment_provider_id, outcome, received_at"),
            @Index(name = "idx_provider_responses_retry_attempt", columnList = "retry_attempt_id")
        })
public class ProviderResponse extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "transaction_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_provider_responses_transaction"))
    private Transaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "payment_provider_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_provider_responses_provider"))
    private PaymentProvider paymentProvider;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "retry_attempt_id",
            foreignKey = @ForeignKey(name = "fk_provider_responses_retry_attempt"))
    private RetryAttempt retryAttempt;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 32)
    private ProviderOperationType operationType = ProviderOperationType.PAYMENT_DISPATCH;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 32)
    private ProviderOutcome outcome;

    @Column(name = "provider_reference", length = 128)
    private String providerReference;

    @Column(name = "http_status_code")
    private Integer httpStatusCode;

    @Column(name = "response_code", length = 64)
    private String responseCode;

    @Column(name = "response_message", length = 500)
    private String responseMessage;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "request_payload", columnDefinition = "TEXT")
    private String requestPayload;

    @Column(name = "raw_payload", columnDefinition = "TEXT")
    private String rawPayload;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected ProviderResponse() {
    }

    public ProviderResponse(
            Transaction transaction,
            PaymentProvider paymentProvider,
            RetryAttempt retryAttempt,
            ProviderOutcome outcome,
            String providerReference,
            Integer httpStatusCode,
            String responseCode,
            String responseMessage,
            long latencyMs,
            String rawPayload,
            Instant receivedAt) {
        this(
                transaction,
                paymentProvider,
                retryAttempt,
                ProviderOperationType.PAYMENT_DISPATCH,
                outcome,
                providerReference,
                httpStatusCode,
                responseCode,
                responseMessage,
                latencyMs,
                null,
                rawPayload,
                receivedAt);
    }

    public ProviderResponse(
            Transaction transaction,
            PaymentProvider paymentProvider,
            RetryAttempt retryAttempt,
            ProviderOperationType operationType,
            ProviderOutcome outcome,
            String providerReference,
            Integer httpStatusCode,
            String responseCode,
            String responseMessage,
            long latencyMs,
            String requestPayload,
            String rawPayload,
            Instant receivedAt) {
        this.transaction = transaction;
        this.paymentProvider = paymentProvider;
        this.retryAttempt = retryAttempt;
        this.operationType = operationType != null ? operationType : ProviderOperationType.PAYMENT_DISPATCH;
        this.outcome = outcome;
        this.providerReference = providerReference;
        this.httpStatusCode = httpStatusCode;
        this.responseCode = responseCode;
        this.responseMessage = responseMessage;
        this.latencyMs = latencyMs;
        this.requestPayload = requestPayload;
        this.rawPayload = rawPayload;
        this.receivedAt = receivedAt;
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

    public RetryAttempt getRetryAttempt() {
        return retryAttempt;
    }

    public ProviderOperationType getOperationType() {
        return operationType;
    }

    public ProviderOutcome getOutcome() {
        return outcome;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public Integer getHttpStatusCode() {
        return httpStatusCode;
    }

    public String getResponseCode() {
        return responseCode;
    }

    public String getResponseMessage() {
        return responseMessage;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public String getRequestPayload() {
        return requestPayload;
    }

    public String getRawPayload() {
        return rawPayload;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ProviderResponse other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
