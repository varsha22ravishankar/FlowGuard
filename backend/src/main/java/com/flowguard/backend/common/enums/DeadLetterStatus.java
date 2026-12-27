package com.flowguard.backend.common.enums;

/**
 * Lifecycle state of a Dead Letter Queue entry for a repeatedly unsuccessful transaction.
 */
public enum DeadLetterStatus {
    OPEN,
    REQUEUED,
    RESOLVED,
    DISCARDED
}
