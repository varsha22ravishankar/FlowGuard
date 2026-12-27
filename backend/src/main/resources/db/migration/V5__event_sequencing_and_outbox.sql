-- ==============================================================================
-- FlowGuard Phase 6: Deterministic Event Sequencing, Structured Event Metadata,
-- and Transactional Outbox Table (V5)
-- Prepares the persistence layer for reliable Transactional Outbox publishing
-- to Kafka in a later phase without introducing Kafka yet.
-- ==============================================================================

-- 1. Enhance transaction_events with deterministic per-transaction sequence numbers & metadata
ALTER TABLE transaction_events
    ADD COLUMN sequence_number BIGINT NOT NULL DEFAULT 1;

ALTER TABLE transaction_events
    ADD COLUMN metadata TEXT;

ALTER TABLE transaction_events
    ADD CONSTRAINT chk_transaction_events_seq CHECK (sequence_number >= 1);

ALTER TABLE transaction_events
    ADD CONSTRAINT uq_transaction_events_tx_seq UNIQUE (transaction_id, sequence_number);

CREATE INDEX idx_transaction_events_tx_seq ON transaction_events (transaction_id, sequence_number);

-- 2. Transactional Outbox table for future Kafka event relay (written in same ACID tx)
CREATE TABLE outbox_events (
    id                  UUID                        NOT NULL,
    aggregate_type      VARCHAR(64)                 NOT NULL,
    aggregate_id        UUID                        NOT NULL,
    sequence_number     BIGINT                      NOT NULL,
    event_type          VARCHAR(64)                 NOT NULL,
    topic               VARCHAR(120)                NOT NULL,
    partition_key       VARCHAR(128)                NOT NULL,
    payload             TEXT                        NOT NULL,
    headers             TEXT,
    status              VARCHAR(24)                 NOT NULL,
    retry_count         INTEGER                     NOT NULL DEFAULT 0,
    next_attempt_at     TIMESTAMP WITH TIME ZONE    NOT NULL,
    published_at        TIMESTAMP WITH TIME ZONE,
    last_error          VARCHAR(500),
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT chk_outbox_events_status CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT chk_outbox_events_seq CHECK (sequence_number >= 1),
    CONSTRAINT chk_outbox_events_retry CHECK (retry_count >= 0)
);

CREATE INDEX idx_outbox_events_status_next ON outbox_events (status, next_attempt_at);
CREATE INDEX idx_outbox_events_aggregate ON outbox_events (aggregate_type, aggregate_id, sequence_number);
