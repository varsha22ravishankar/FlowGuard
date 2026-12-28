package com.flowguard.backend.common.enums;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Validated lifecycle states for a financial transaction in FlowGuard.
 *
 * <p>Every state transition is checked against an explicit transition matrix so
 * transactions cannot jump to invalid states (for example, mutating a settled
 * {@link #SUCCESS} transaction or bypassing processing).</p>
 */
public enum TransactionStatus {
    CREATED,
    PROCESSING,
    SUCCESS,
    FAILED,
    PENDING,
    RECONCILIATION_REQUIRED;

    private static final Map<TransactionStatus, Set<TransactionStatus>> ALLOWED_TRANSITIONS;

    static {
        EnumMap<TransactionStatus, Set<TransactionStatus>> transitions = new EnumMap<>(TransactionStatus.class);
        transitions.put(CREATED, EnumSet.of(PROCESSING, FAILED));
        transitions.put(PROCESSING, EnumSet.of(SUCCESS, FAILED, PENDING, RECONCILIATION_REQUIRED));
        transitions.put(PENDING, EnumSet.of(SUCCESS, FAILED, RECONCILIATION_REQUIRED));
        transitions.put(FAILED, EnumSet.of(PROCESSING, RECONCILIATION_REQUIRED));
        transitions.put(RECONCILIATION_REQUIRED, EnumSet.of(SUCCESS, FAILED));
        transitions.put(SUCCESS, EnumSet.noneOf(TransactionStatus.class));

        EnumMap<TransactionStatus, Set<TransactionStatus>> immutable = new EnumMap<>(TransactionStatus.class);
        transitions.forEach((status, targets) -> immutable.put(status, Collections.unmodifiableSet(targets)));
        ALLOWED_TRANSITIONS = Collections.unmodifiableMap(immutable);
    }

    public boolean canTransitionTo(TransactionStatus target) {
        return target != null && ALLOWED_TRANSITIONS.get(this).contains(target);
    }

    public Set<TransactionStatus> allowedTransitions() {
        return ALLOWED_TRANSITIONS.get(this);
    }

    public boolean isTerminal() {
        return ALLOWED_TRANSITIONS.get(this).isEmpty();
    }
}
