-- =============================================================================
-- V190 — Attempt tracking and cancel reason on eway_bill (Phase 2)
--
-- Provider calls now run after the booking / dispatch commits, on a background thread.
-- A call is claimed first (IN_FLIGHT, with a fresh request id), made outside any database
-- transaction, then its outcome is written. UNKNOWN means the call timed out and may have
-- gone through, so the next Part-A attempt looks the bill up before raising a new one.
-- =============================================================================

ALTER TABLE eway_bill
    ADD COLUMN last_request_id      BINARY(16)  NULL COMMENT 'Request id of the latest provider call' AFTER retry_count,
    ADD COLUMN last_attempt_outcome VARCHAR(12) NULL COMMENT 'IN_FLIGHT, SUCCESS, REJECTED, UNKNOWN, ERROR' AFTER last_request_id,
    ADD COLUMN last_attempt_at      TIMESTAMP(6) NULL AFTER last_attempt_outcome,
    ADD COLUMN cancel_reason_code   VARCHAR(20) NULL COMMENT 'DUPLICATE, ORDER_CANCELLED, DATA_ENTRY_MISTAKE, OTHERS' AFTER last_attempt_at,
    ADD COLUMN part_b_count         INT NOT NULL DEFAULT 0 COMMENT 'Vehicle details sent so far (one per dispatch leg)' AFTER cancel_reason_code,
    ADD KEY idx_eway_bill_attempt (company_id, status, last_attempt_outcome, last_attempt_at);
