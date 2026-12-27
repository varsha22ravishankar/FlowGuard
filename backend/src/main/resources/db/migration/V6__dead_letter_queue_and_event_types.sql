-- ==============================================================================
-- FlowGuard Phase 6: Dead Letter Queue & Recovery Event Types (V6)
-- Adds dead_letter_entries for transactions exhausting controlled retry budgets
-- and extends transaction_events check constraint with DEAD_LETTERED.
-- ==============================================================================

ALTER TABLE transaction_events
    DROP CONSTRAINT chk_transaction_events_type;

ALTER TABLE transaction_events
    ADD CONSTRAINT chk_transaction_events_type CHECK (event_type IN (
        'TRANSACTION_CREATED',
        'PROVIDER_DISPATCHED',
        'PROVIDER_RESPONSE_RECEIVED',
        'STATUS_CHANGED',
        'IDEMPOTENCY_REPLAYED',
        'IDEMPOTENCY_CONFLICT',
        'RETRY_SCHEDULED',
        'RETRY_EXECUTED',
        'RECONCILIATION_FLAGGED',
        'RECONCILIATION_RESOLVED',
        'ANOMALY_DETECTED',
        'DEAD_LETTERED'
    ));

CREATE TABLE dead_letter_entries (
    id                      UUID                        NOT NULL,
    transaction_id          UUID                        NOT NULL,
    payment_provider_id     UUID                        NOT NULL,
    status                  VARCHAR(24)                 NOT NULL,
    failure_category        VARCHAR(64)                 NOT NULL,
    total_attempts          INTEGER                     NOT NULL,
    last_error_code         VARCHAR(64),
    last_error_message      VARCHAR(500),
    payload                 TEXT,
    dead_lettered_at        TIMESTAMP WITH TIME ZONE    NOT NULL,
    resolved_at             TIMESTAMP WITH TIME ZONE,
    resolution_notes        TEXT,
    created_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_dead_letter_entries PRIMARY KEY (id),
    CONSTRAINT uq_dead_letter_entries_tx_id UNIQUE (transaction_id),
    CONSTRAINT fk_dead_letter_entries_tx FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT fk_dead_letter_entries_provider FOREIGN KEY (payment_provider_id) REFERENCES payment_providers (id),
    CONSTRAINT chk_dead_letter_status CHECK (status IN ('OPEN', 'REQUEUED', 'RESOLVED', 'DISCARDED')),
    CONSTRAINT chk_dead_letter_attempts CHECK (total_attempts >= 0)
);

CREATE INDEX idx_dead_letter_status_at ON dead_letter_entries (status, dead_lettered_at);
CREATE INDEX idx_dead_letter_provider ON dead_letter_entries (payment_provider_id, status);
