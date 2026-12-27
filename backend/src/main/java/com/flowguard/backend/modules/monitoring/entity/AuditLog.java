package com.flowguard.backend.modules.monitoring.entity;

import com.flowguard.backend.common.persistence.BaseAuditableEntity;
import com.flowguard.backend.modules.auth.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Append-only compliance and security audit log recording operator and system actions
 * across FlowGuard entities, linked via correlation ID.
 */
@Entity
@Immutable
@Table(
        name = "audit_logs",
        indexes = {
            @Index(name = "idx_audit_logs_entity", columnList = "entity_type, entity_id"),
            @Index(name = "idx_audit_logs_actor_occurred", columnList = "actor_user_id, occurred_at"),
            @Index(name = "idx_audit_logs_correlation_id", columnList = "correlation_id"),
            @Index(name = "idx_audit_logs_action_occurred", columnList = "action, occurred_at")
        })
public class AuditLog extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "actor_user_id",
            foreignKey = @ForeignKey(name = "fk_audit_logs_actor"))
    private User actor;

    @Column(name = "actor_identifier", nullable = false, length = 100)
    private String actorIdentifier;

    @Column(name = "action", nullable = false, length = 80)
    private String action;

    @Column(name = "entity_type", nullable = false, length = 64)
    private String entityType;

    @Column(name = "entity_id")
    private UUID entityId;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "details", columnDefinition = "TEXT")
    private String details;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected AuditLog() {
    }

    public AuditLog(
            User actor,
            String actorIdentifier,
            String action,
            String entityType,
            UUID entityId,
            String correlationId,
            String ipAddress,
            String details,
            Instant occurredAt) {
        this.actor = actor;
        this.actorIdentifier = actorIdentifier;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.correlationId = correlationId;
        this.ipAddress = ipAddress;
        this.details = details;
        this.occurredAt = occurredAt;
    }

    @PreUpdate
    private void preventUpdate() {
        throw new UnsupportedOperationException("AuditLog is append-only and cannot be updated");
    }

    @PreRemove
    private void preventDelete() {
        throw new UnsupportedOperationException("AuditLog is append-only and cannot be deleted");
    }

    public UUID getId() {
        return id;
    }

    public User getActor() {
        return actor;
    }

    public String getActorIdentifier() {
        return actorIdentifier;
    }

    public String getAction() {
        return action;
    }

    public String getEntityType() {
        return entityType;
    }

    public UUID getEntityId() {
        return entityId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getIpAddress() {
        return ipAddress;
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
        if (!(o instanceof AuditLog other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
