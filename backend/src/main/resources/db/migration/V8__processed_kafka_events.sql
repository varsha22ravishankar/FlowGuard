-- =============================================================================
-- FlowGuard Phase 11: Idempotent Kafka Consumer Deduplication & Ordering Table
-- Guarantees at-least-once Kafka deliveries are processed exactly once per
-- consumer group and enables per-aggregate monotonic sequence verification.
-- =============================================================================

CREATE TABLE processed_kafka_events (
    id              UUID PRIMARY KEY,
    event_id        VARCHAR(128) NOT NULL,
    consumer_group  VARCHAR(120) NOT NULL,
    topic           VARCHAR(120) NOT NULL,
    partition_num   INTEGER NOT NULL,
    record_offset   BIGINT NOT NULL,
    aggregate_id    UUID NOT NULL,
    sequence_number BIGINT NOT NULL,
    event_type      VARCHAR(64) NOT NULL,
    processed_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_processed_kafka_event_group UNIQUE (event_id, consumer_group),
    CONSTRAINT chk_processed_kafka_seq_positive CHECK (sequence_number >= 1)
);

CREATE INDEX idx_processed_kafka_agg_seq
    ON processed_kafka_events (aggregate_id, consumer_group, sequence_number DESC);
