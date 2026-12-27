package com.flowguard.backend.common.enums;

/**
 * Canonical domain event types recorded in the append-only transaction event history.
 */
public enum EventType {
    TRANSACTION_CREATED,
    PROVIDER_DISPATCHED,
    PROVIDER_RESPONSE_RECEIVED,
    STATUS_CHANGED,
    IDEMPOTENCY_REPLAYED,
    IDEMPOTENCY_CONFLICT,
    RETRY_SCHEDULED,
    RETRY_EXECUTED,
    RECONCILIATION_FLAGGED,
    RECONCILIATION_RESOLVED,
    ANOMALY_DETECTED,
    DEAD_LETTERED
}
