package com.flowguard.backend.modules.provider.entity;

import com.flowguard.backend.common.enums.ProviderStatus;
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
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Simulated payment provider configuration including availability state, latency,
 * failure/timeout probability profiles, and retry limits.
 */
@Entity
@Table(
        name = "payment_providers",
        uniqueConstraints = {
            @UniqueConstraint(name = "uq_payment_providers_code", columnNames = "code")
        },
        indexes = {
            @Index(name = "idx_payment_providers_status_active", columnList = "status, active")
        })
public class PaymentProvider extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "code", nullable = false, length = 50)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ProviderStatus status;

    @Column(name = "base_latency_ms", nullable = false)
    private int baseLatencyMs;

    @Column(name = "failure_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal failureRate;

    @Column(name = "timeout_rate", nullable = false, precision = 5, scale = 4)
    private BigDecimal timeoutRate;

    @Column(name = "max_retry_attempts", nullable = false)
    private int maxRetryAttempts;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    protected PaymentProvider() {
    }

    public PaymentProvider(
            String code,
            String name,
            ProviderStatus status,
            int baseLatencyMs,
            BigDecimal failureRate,
            BigDecimal timeoutRate,
            int maxRetryAttempts) {
        this.code = code;
        this.name = name;
        this.status = status;
        this.baseLatencyMs = baseLatencyMs;
        this.failureRate = failureRate;
        this.timeoutRate = timeoutRate;
        this.maxRetryAttempts = maxRetryAttempts;
        this.active = true;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public ProviderStatus getStatus() {
        return status;
    }

    public void setStatus(ProviderStatus status) {
        this.status = status;
    }

    public int getBaseLatencyMs() {
        return baseLatencyMs;
    }

    public void setBaseLatencyMs(int baseLatencyMs) {
        this.baseLatencyMs = baseLatencyMs;
    }

    public BigDecimal getFailureRate() {
        return failureRate;
    }

    public void setFailureRate(BigDecimal failureRate) {
        this.failureRate = failureRate;
    }

    public BigDecimal getTimeoutRate() {
        return timeoutRate;
    }

    public void setTimeoutRate(BigDecimal timeoutRate) {
        this.timeoutRate = timeoutRate;
    }

    public int getMaxRetryAttempts() {
        return maxRetryAttempts;
    }

    public void setMaxRetryAttempts(int maxRetryAttempts) {
        this.maxRetryAttempts = maxRetryAttempts;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PaymentProvider other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
