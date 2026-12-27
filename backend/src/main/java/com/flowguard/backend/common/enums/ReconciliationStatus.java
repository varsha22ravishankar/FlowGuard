package com.flowguard.backend.common.enums;

/**
 * Workflow status of a ledger reconciliation case for an ambiguous or stale transaction.
 */
public enum ReconciliationStatus {
    OPEN,
    IN_PROGRESS,
    RESOLVED_SUCCESS,
    RESOLVED_FAILED,
    ESCALATED
}
