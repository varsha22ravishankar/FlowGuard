package com.flowguard.backend.common.enums;

/**
 * Lifecycle state of an idempotency record protecting mutating API calls.
 */
public enum IdempotencyStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}
