package com.flowguard.backend.common.enums;

/**
 * Execution state of a scheduled recovery retry attempt.
 */
public enum RetryStatus {
    SCHEDULED,
    IN_PROGRESS,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
