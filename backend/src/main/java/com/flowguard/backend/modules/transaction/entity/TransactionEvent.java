package com.flowguard.backend.modules.transaction.entity;

import com.flowguard.backend.common.enums.EventType;
import com.flowguard.backend.common.enums.TransactionStatus;
import com.flowguard.backend.common.persistence.BaseAuditableEntity;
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
 * Append-only domain event entry capturing every state transition and reliability
 * milestone across a transaction's lifecycle.
 */
@Entity
@Table(
        name = "transaction_events",
        indexes = {
            @Index(name = "idx_transaction_events_tx_occurred", columnList = "transaction_id, occurred_at"),
            @Index(name = "idx_transaction_events_type_occurred", columnList = "event_type, occurred_at"),
            @Index(name = "idx_transaction_events_correlation_id", columnList = "correlation_id")
        })
public class TransactionEvent extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "transaction_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_transaction_events_transaction"))
    private Transaction transaction;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 48)
    private EventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 40)
    private TransactionStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", length = 40)
    private TransactionStatus toStatus;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "actor", nullable = false, length = 100)
    private String actor;

    @Column(name = "details", columnDefinition = "TEXT")
    private String details;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected TransactionEvent() {
    }

    public TransactionEvent(
            Transaction transaction,
            EventType eventType,
            TransactionStatus fromStatus,
            TransactionStatus toStatus,
            String correlationId,
            String actor,
            String details,
            Instant occurredAt) {
        this.transaction = transaction;
        this.eventType = eventType;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.correlationId = correlationId;
        this.actor = actor;
        this.details = details;
        this.occurredAt = occurredAt;
    }

    public UUID getId() {
        return id;
    }

    public Transaction getTransaction() {
        return transaction;
    }

    public EventType getEventType() {
        return eventType;
    }

    public TransactionStatus getFromStatus() {
        return fromStatus;
    }

    public TransactionStatus getToStatus() {
        return toStatus;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getActor() {
        return actor;
    }

    public String getDetails() {
        return details;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TransactionEvent other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
