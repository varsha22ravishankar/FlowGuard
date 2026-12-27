-- ==============================================================================
-- FlowGuard Phase 4: Record provider request payloads & operation type (V3)
-- Ensures every provider dispatch and status verification stores both the
-- outbound request payload and the inbound response payload for full auditability.
-- ==============================================================================

ALTER TABLE provider_responses
    ADD COLUMN operation_type VARCHAR(32) NOT NULL DEFAULT 'PAYMENT_DISPATCH';

ALTER TABLE provider_responses
    ADD COLUMN request_payload TEXT;

ALTER TABLE provider_responses
    ADD CONSTRAINT chk_provider_responses_operation_type CHECK (
        operation_type IN ('PAYMENT_DISPATCH', 'STATUS_VERIFICATION')
    );
