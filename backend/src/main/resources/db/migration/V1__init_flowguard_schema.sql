-- ==============================================================================
-- FlowGuard Phase 2: Core PostgreSQL Schema Migration (V1)
-- Covers all 10 domain entities with UUID keys, NUMERIC monetary values,
-- foreign keys, unique constraints, domain CHECK constraints, UTC timestamps,
-- and operational query indexes.
-- ==============================================================================

-- 1. Users (Operators & Administrators)
CREATE TABLE users (
    id              UUID                        NOT NULL,
    username        VARCHAR(64)                 NOT NULL,
    email           VARCHAR(255)                NOT NULL,
    password_hash   VARCHAR(255)                NOT NULL,
    full_name       VARCHAR(120)                NOT NULL,
    role            VARCHAR(32)                 NOT NULL,
    active          BOOLEAN                     NOT NULL DEFAULT TRUE,
    last_login_at   TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uq_users_username UNIQUE (username),
    CONSTRAINT uq_users_email UNIQUE (email),
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'OPERATOR'))
);

CREATE INDEX idx_users_role_active ON users (role, active);

-- 2. Payment Providers (Simulated / External Rails & Failure Profiles)
CREATE TABLE payment_providers (
    id                  UUID                        NOT NULL,
    code                VARCHAR(50)                 NOT NULL,
    name                VARCHAR(120)                NOT NULL,
    status              VARCHAR(32)                 NOT NULL,
    base_latency_ms     INTEGER                     NOT NULL,
    failure_rate        NUMERIC(5, 4)               NOT NULL,
    timeout_rate        NUMERIC(5, 4)               NOT NULL,
    max_retry_attempts  INTEGER                     NOT NULL,
    active              BOOLEAN                     NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_payment_providers PRIMARY KEY (id),
    CONSTRAINT uq_payment_providers_code UNIQUE (code),
    CONSTRAINT chk_payment_providers_status CHECK (status IN ('ACTIVE', 'DEGRADED', 'DISABLED')),
    CONSTRAINT chk_payment_providers_latency CHECK (base_latency_ms >= 0),
    CONSTRAINT chk_payment_providers_failure_rate CHECK (failure_rate >= 0 AND failure_rate <= 1),
    CONSTRAINT chk_payment_providers_timeout_rate CHECK (timeout_rate >= 0 AND timeout_rate <= 1),
    CONSTRAINT chk_payment_providers_max_retries CHECK (max_retry_attempts >= 0)
);

CREATE INDEX idx_payment_providers_status_active ON payment_providers (status, active);

-- 3. Transactions (Core Financial Transaction Aggregate Root)
CREATE TABLE transactions (
    id                          UUID                        NOT NULL,
    reference_code              VARCHAR(64)                 NOT NULL,
    idempotency_key             VARCHAR(128),
    payment_provider_id         UUID                        NOT NULL,
    initiated_by_user_id        UUID,
    payer_identifier            VARCHAR(120)                NOT NULL,
    payee_identifier            VARCHAR(120)                NOT NULL,
    amount                      NUMERIC(19, 4)              NOT NULL,
    currency                    VARCHAR(3)                  NOT NULL,
    status                      VARCHAR(40)                 NOT NULL,
    provider_transaction_ref    VARCHAR(128),
    correlation_id              VARCHAR(64)                 NOT NULL,
    failure_reason              VARCHAR(500),
    retry_count                 INTEGER                     NOT NULL DEFAULT 0,
    version                     BIGINT                      NOT NULL DEFAULT 0,
    completed_at                TIMESTAMP WITH TIME ZONE,
    created_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_transactions PRIMARY KEY (id),
    CONSTRAINT uq_transactions_reference_code UNIQUE (reference_code),
    CONSTRAINT uq_transactions_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_transactions_provider FOREIGN KEY (payment_provider_id) REFERENCES payment_providers (id),
    CONSTRAINT fk_transactions_initiated_by FOREIGN KEY (initiated_by_user_id) REFERENCES users (id),
    CONSTRAINT chk_transactions_amount CHECK (amount > 0),
    CONSTRAINT chk_transactions_retry_count CHECK (retry_count >= 0),
    CONSTRAINT chk_transactions_status CHECK (status IN (
        'CREATED', 'PROCESSING', 'SUCCESS', 'FAILED', 'PENDING', 'RECONCILIATION_REQUIRED'
    ))
);

CREATE INDEX idx_transactions_status_created_at ON transactions (status, created_at);
CREATE INDEX idx_transactions_provider_status ON transactions (payment_provider_id, status);
CREATE INDEX idx_transactions_correlation_id ON transactions (correlation_id);
CREATE INDEX idx_transactions_initiated_by ON transactions (initiated_by_user_id);

-- 4. Idempotency Records (Replay Safety & Payload Conflict Detection)
CREATE TABLE idempotency_records (
    id                      UUID                        NOT NULL,
    idempotency_key         VARCHAR(128)                NOT NULL,
    request_hash            VARCHAR(64)                 NOT NULL,
    endpoint                VARCHAR(150)                NOT NULL,
    status                  VARCHAR(32)                 NOT NULL,
    response_http_status    INTEGER,
    response_payload        TEXT,
    transaction_id          UUID,
    expires_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    created_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (id),
    CONSTRAINT uq_idempotency_records_key UNIQUE (idempotency_key),
    CONSTRAINT uq_idempotency_records_transaction_id UNIQUE (transaction_id),
    CONSTRAINT fk_idempotency_records_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT chk_idempotency_records_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_idempotency_records_expires_at ON idempotency_records (expires_at);
CREATE INDEX idx_idempotency_records_status ON idempotency_records (status);

-- 5. Transaction Events (Append-Only Lifecycle Event History)
CREATE TABLE transaction_events (
    id                  UUID                        NOT NULL,
    transaction_id      UUID                        NOT NULL,
    event_type          VARCHAR(48)                 NOT NULL,
    from_status         VARCHAR(40),
    to_status           VARCHAR(40),
    correlation_id      VARCHAR(64)                 NOT NULL,
    actor               VARCHAR(100)                NOT NULL,
    details             TEXT,
    occurred_at         TIMESTAMP WITH TIME ZONE    NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_transaction_events PRIMARY KEY (id),
    CONSTRAINT fk_transaction_events_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT chk_transaction_events_type CHECK (event_type IN (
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
        'ANOMALY_DETECTED'
    ))
);

CREATE INDEX idx_transaction_events_tx_occurred ON transaction_events (transaction_id, occurred_at);
CREATE INDEX idx_transaction_events_type_occurred ON transaction_events (event_type, occurred_at);
CREATE INDEX idx_transaction_events_correlation_id ON transaction_events (correlation_id);

-- 6. Retry Attempts (Controlled Exponential-Backoff Recovery Tracking)
CREATE TABLE retry_attempts (
    id                  UUID                        NOT NULL,
    transaction_id      UUID                        NOT NULL,
    attempt_number      INTEGER                     NOT NULL,
    status              VARCHAR(32)                 NOT NULL,
    backoff_delay_ms    BIGINT                      NOT NULL,
    scheduled_at        TIMESTAMP WITH TIME ZONE    NOT NULL,
    executed_at         TIMESTAMP WITH TIME ZONE,
    completed_at        TIMESTAMP WITH TIME ZONE,
    error_code          VARCHAR(64),
    error_message       VARCHAR(500),
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_retry_attempts PRIMARY KEY (id),
    CONSTRAINT uq_retry_attempts_tx_attempt UNIQUE (transaction_id, attempt_number),
    CONSTRAINT fk_retry_attempts_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT chk_retry_attempts_number CHECK (attempt_number >= 1),
    CONSTRAINT chk_retry_attempts_backoff CHECK (backoff_delay_ms >= 0),
    CONSTRAINT chk_retry_attempts_status CHECK (status IN (
        'SCHEDULED', 'IN_PROGRESS', 'SUCCEEDED', 'FAILED', 'CANCELLED'
    ))
);

CREATE INDEX idx_retry_attempts_status_scheduled ON retry_attempts (status, scheduled_at);

-- 7. Provider Responses (Raw & Normalized Provider Dispatch Telemetry)
CREATE TABLE provider_responses (
    id                  UUID                        NOT NULL,
    transaction_id      UUID                        NOT NULL,
    payment_provider_id UUID                        NOT NULL,
    retry_attempt_id    UUID,
    outcome             VARCHAR(32)                 NOT NULL,
    provider_reference  VARCHAR(128),
    http_status_code    INTEGER,
    response_code       VARCHAR(64),
    response_message    VARCHAR(500),
    latency_ms          BIGINT                      NOT NULL,
    raw_payload         TEXT,
    received_at         TIMESTAMP WITH TIME ZONE    NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_provider_responses PRIMARY KEY (id),
    CONSTRAINT fk_provider_responses_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT fk_provider_responses_provider FOREIGN KEY (payment_provider_id) REFERENCES payment_providers (id),
    CONSTRAINT fk_provider_responses_retry_attempt FOREIGN KEY (retry_attempt_id) REFERENCES retry_attempts (id),
    CONSTRAINT chk_provider_responses_outcome CHECK (outcome IN ('SUCCESS', 'FAILURE', 'TIMEOUT', 'PENDING')),
    CONSTRAINT chk_provider_responses_latency CHECK (latency_ms >= 0)
);

CREATE INDEX idx_provider_responses_tx_received ON provider_responses (transaction_id, received_at);
CREATE INDEX idx_provider_responses_provider_outcome ON provider_responses (payment_provider_id, outcome, received_at);
CREATE INDEX idx_provider_responses_retry_attempt ON provider_responses (retry_attempt_id);

-- 8. Reconciliation Records (Ambiguous Settlement Verification & Discrepancy Resolution)
CREATE TABLE reconciliation_records (
    id                          UUID                        NOT NULL,
    transaction_id              UUID                        NOT NULL,
    resolved_by_user_id         UUID,
    status                      VARCHAR(32)                 NOT NULL,
    expected_status             VARCHAR(40)                 NOT NULL,
    provider_reported_status    VARCHAR(40),
    expected_amount             NUMERIC(19, 4)              NOT NULL,
    provider_reported_amount    NUMERIC(19, 4),
    discrepancy_reason          VARCHAR(500)                NOT NULL,
    resolution_notes            TEXT,
    flagged_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    resolved_at                 TIMESTAMP WITH TIME ZONE,
    created_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at                  TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_reconciliation_records PRIMARY KEY (id),
    CONSTRAINT fk_reconciliation_records_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT fk_reconciliation_records_resolved_by FOREIGN KEY (resolved_by_user_id) REFERENCES users (id),
    CONSTRAINT chk_reconciliation_expected_amount CHECK (expected_amount > 0),
    CONSTRAINT chk_reconciliation_provider_amount CHECK (
        provider_reported_amount IS NULL OR provider_reported_amount >= 0
    ),
    CONSTRAINT chk_reconciliation_records_status CHECK (status IN (
        'OPEN', 'IN_PROGRESS', 'RESOLVED_SUCCESS', 'RESOLVED_FAILED', 'ESCALATED'
    ))
);

CREATE INDEX idx_reconciliation_records_status_flagged ON reconciliation_records (status, flagged_at);
CREATE INDEX idx_reconciliation_records_tx ON reconciliation_records (transaction_id);
CREATE INDEX idx_reconciliation_records_resolved_by ON reconciliation_records (resolved_by_user_id);

-- 9. Anomaly Alerts (Threshold & ML Anomaly Detection Signals)
CREATE TABLE anomaly_alerts (
    id                      UUID                        NOT NULL,
    transaction_id          UUID,
    payment_provider_id     UUID,
    acknowledged_by_user_id UUID,
    alert_type              VARCHAR(64)                 NOT NULL,
    severity                VARCHAR(24)                 NOT NULL,
    status                  VARCHAR(24)                 NOT NULL,
    anomaly_score           NUMERIC(6, 4)               NOT NULL,
    summary                 VARCHAR(500)                NOT NULL,
    metadata                TEXT,
    detected_at             TIMESTAMP WITH TIME ZONE    NOT NULL,
    resolved_at             TIMESTAMP WITH TIME ZONE,
    created_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_anomaly_alerts PRIMARY KEY (id),
    CONSTRAINT fk_anomaly_alerts_transaction FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT fk_anomaly_alerts_provider FOREIGN KEY (payment_provider_id) REFERENCES payment_providers (id),
    CONSTRAINT fk_anomaly_alerts_ack_by FOREIGN KEY (acknowledged_by_user_id) REFERENCES users (id),
    CONSTRAINT chk_anomaly_alerts_severity CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT chk_anomaly_alerts_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED', 'FALSE_POSITIVE')),
    CONSTRAINT chk_anomaly_alerts_score CHECK (anomaly_score >= 0 AND anomaly_score <= 1)
);

CREATE INDEX idx_anomaly_alerts_status_severity ON anomaly_alerts (status, severity, detected_at);
CREATE INDEX idx_anomaly_alerts_tx ON anomaly_alerts (transaction_id);
CREATE INDEX idx_anomaly_alerts_provider ON anomaly_alerts (payment_provider_id);

-- 10. Audit Logs (Compliance & Operator Action Trail)
CREATE TABLE audit_logs (
    id                  UUID                        NOT NULL,
    actor_user_id       UUID,
    actor_identifier    VARCHAR(100)                NOT NULL,
    action              VARCHAR(80)                 NOT NULL,
    entity_type         VARCHAR(64)                 NOT NULL,
    entity_id           UUID,
    correlation_id      VARCHAR(64)                 NOT NULL,
    ip_address          VARCHAR(45),
    details             TEXT,
    occurred_at         TIMESTAMP WITH TIME ZONE    NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    updated_at          TIMESTAMP WITH TIME ZONE    NOT NULL,
    CONSTRAINT pk_audit_logs PRIMARY KEY (id),
    CONSTRAINT fk_audit_logs_actor FOREIGN KEY (actor_user_id) REFERENCES users (id)
);

CREATE INDEX idx_audit_logs_entity ON audit_logs (entity_type, entity_id);
CREATE INDEX idx_audit_logs_actor_occurred ON audit_logs (actor_user_id, occurred_at);
CREATE INDEX idx_audit_logs_correlation_id ON audit_logs (correlation_id);
CREATE INDEX idx_audit_logs_action_occurred ON audit_logs (action, occurred_at);
