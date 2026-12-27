package com.flowguard.backend.common.enums;

/**
 * Operational state of a per-provider circuit breaker protecting downstream payment rails
 * from retry storms during outages.
 */
public enum CircuitBreakerState {
    CLOSED,
    OPEN,
    HALF_OPEN
}
