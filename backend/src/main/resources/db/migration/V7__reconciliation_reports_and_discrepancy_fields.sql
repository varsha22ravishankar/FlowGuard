-- ==============================================================================
-- FlowGuard Phase 7: Reconciliation Reports & Discrepancy Classification (V7)
-- Adds reconciliation_reports for run-level summaries and enriches
-- reconciliation_records to capture discrepancy types, currencies, report linkage,
-- and orphan provider-only records (MISSING_INTERNALLY).
-- ==============================================================================

CREATE TABLE reconciliation_reports (
    id                          UUID                        NOT NULL,
    provider_code               VARCHAR(50),
    window_start                TIMESTAMP WITH TIME ZONE,
    window_end                  TIMESTAMP WITH TIME ZONE,
    status                      VARCHAR(32)                 NOT NULL,
    total_internal_records      INTEGER                     NOT NULL,
    total_provider_records      INTEGER                     NOT NULL,
    matched_count               INTEGER                     NOT NULL,
    discrepancy_count           INTEGER                     NOT NULL,
    missing_in_provider_count   INTEGER                     NOT NULL,
    missing_internally_count    INTEGER                     NOT NULL,
    amount_mismatch_count       INTEGER                     NOT NULL,
    currency_mismatch_count     INTEGER                     NOT NULL,
    status_mismatch_count       INTEGER                     NOT NULL,
    total_internal_amount       NUMERIC(19, 4)              NOT NULL,
    total_provider_amount       NUMERIC(19, 4)              NOT NULL,
    total_discrepancy_amount    NUMERIC(19, 4)              NOT NULL,
    triggered_by                VARCHAR(100)                NOT NULL,
    correlation_id              VARCHAR(64)                 NOT NULL,
    executed_at                 TIMESTAMP WITH TIME ZONE    NOT NULL,
    created_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_reconciliation_reports PRIMARY KEY (id),
    CONSTRAINT chk_reconciliation_reports_status CHECK (status IN ('COMPLETED', 'COMPLETED_WITH_DISCREPANCIES'))
);

CREATE INDEX idx_reconciliation_reports_exec ON reconciliation_reports (executed_at);
CREATE INDEX idx_reconciliation_reports_provider ON reconciliation_reports (provider_code, executed_at);

ALTER TABLE reconciliation_records
    ALTER COLUMN transaction_id DROP NOT NULL;

ALTER TABLE reconciliation_records
    DROP CONSTRAINT chk_reconciliation_expected_amount;

ALTER TABLE reconciliation_records
    ADD CONSTRAINT chk_reconciliation_expected_amount CHECK (expected_amount >= 0);

ALTER TABLE reconciliation_records
    ADD COLUMN report_id UUID;

ALTER TABLE reconciliation_records
    ADD COLUMN discrepancy_type VARCHAR(40) NOT NULL DEFAULT 'STATUS_MISMATCH';

ALTER TABLE reconciliation_records
    ADD COLUMN expected_currency VARCHAR(3);

ALTER TABLE reconciliation_records
    ADD COLUMN provider_reported_currency VARCHAR(3);

ALTER TABLE reconciliation_records
    ADD COLUMN provider_code VARCHAR(50);

ALTER TABLE reconciliation_records
    ADD COLUMN external_reference VARCHAR(128);

ALTER TABLE reconciliation_records
    ADD CONSTRAINT fk_reconciliation_records_report
    FOREIGN KEY (report_id) REFERENCES reconciliation_reports (id);

ALTER TABLE reconciliation_records
    ADD CONSTRAINT chk_reconciliation_discrepancy_type CHECK (discrepancy_type IN (
        'MISSING_IN_PROVIDER',
        'MISSING_INTERNALLY',
        'AMOUNT_MISMATCH',
        'CURRENCY_MISMATCH',
        'STATUS_MISMATCH',
        'MULTIPLE_MISMATCHES'
    ));

CREATE INDEX idx_reconciliation_records_report ON reconciliation_records (report_id);
CREATE INDEX idx_reconciliation_records_type ON reconciliation_records (discrepancy_type, status);
