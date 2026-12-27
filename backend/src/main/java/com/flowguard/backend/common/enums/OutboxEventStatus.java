package com.flowguard.backend.common.enums;

/**
 * Publishing lifecycle state of a transactional outbox entry destined for an external
 * message broker (e.g., Apache Kafka in a future phase).
 */
public enum OutboxEventStatus {
    PENDING,
    PROCESSING,
    PUBLISHED,
    FAILED
}
