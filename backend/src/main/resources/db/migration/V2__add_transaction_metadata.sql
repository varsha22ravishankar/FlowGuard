-- ==============================================================================
-- FlowGuard Phase 3: Add transaction metadata column (V2)
-- Stores serialized JSON metadata supplied with incoming transaction requests.
-- ==============================================================================

ALTER TABLE transactions
    ADD COLUMN metadata TEXT;
