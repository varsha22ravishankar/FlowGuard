-- ==============================================================================
-- FlowGuard Phase 5: Enhance idempotency_records for full request association
-- and multi-operation protection (creation + provider dispatch) per transaction (V4).
-- Keeps uq_idempotency_records_key strictly UNIQUE at the database level.
-- ==============================================================================

ALTER TABLE idempotency_records
    ADD COLUMN request_payload TEXT;

ALTER TABLE idempotency_records
    DROP CONSTRAINT fk_idempotency_records_transaction;

ALTER TABLE idempotency_records
    DROP CONSTRAINT uq_idempotency_records_transaction_id;

CREATE INDEX idx_idempotency_records_transaction_id ON idempotency_records (transaction_id);

ALTER TABLE idempotency_records
    ADD CONSTRAINT fk_idempotency_records_transaction
    FOREIGN KEY (transaction_id) REFERENCES transactions (id);
