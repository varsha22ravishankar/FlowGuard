package com.flowguard.backend.common.enums;

/**
 * Classifies discrepancies discovered when comparing internal FlowGuard transactions
 * against payment-provider settlement records.
 */
public enum DiscrepancyType {
    MISSING_IN_PROVIDER,
    MISSING_INTERNALLY,
    AMOUNT_MISMATCH,
    CURRENCY_MISMATCH,
    STATUS_MISMATCH,
    MULTIPLE_MISMATCHES
}
