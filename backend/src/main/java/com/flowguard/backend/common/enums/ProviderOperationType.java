package com.flowguard.backend.common.enums;

/**
 * Distinguishes initial/retry payment dispatch calls from post-timeout or pending
 * outcome verification queries made against a payment provider.
 */
public enum ProviderOperationType {
    PAYMENT_DISPATCH,
    STATUS_VERIFICATION
}
