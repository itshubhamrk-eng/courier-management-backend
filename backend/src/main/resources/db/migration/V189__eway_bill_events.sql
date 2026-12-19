-- =============================================================================
-- V189 — E-Way Bill call log (Phase 2)
--
-- One row per call to an E-Way Bill provider (Part-A, Part-B, cancel, lookup), written in
-- its own transaction so a failed call is still on record. Payloads are this system's own
-- request/result records, with credential-like keys masked before they are written; raw
-- HTTP bodies are never stored.
-- =============================================================================

CREATE TABLE eway_bill_events (
    id           BINARY(16) NOT NULL,
    company_id   BINARY(16) NOT NULL,
    eway_bill_id BINARY(16) NOT NULL,

    operation     VARCHAR(12)  NOT NULL COMMENT 'PART_A, PART_B, CANCEL, LOOKUP',
    request_id    BINARY(16)   NOT NULL COMMENT 'One per attempt; sent to the provider where it takes one',
    provider_name VARCHAR(30)  NULL,
    gstin         VARCHAR(15)  NULL COMMENT 'GSTIN of the GSP account used, when one was',
    outcome       VARCHAR(12)  NOT NULL COMMENT 'SUCCESS, REJECTED, UNKNOWN (timeout: may have gone through), ERROR',
    message       VARCHAR(1000) NULL,
    request_payload  MEDIUMTEXT NULL,
    response_payload MEDIUMTEXT NULL,
    duration_ms   BIGINT       NULL,
    attempted_at  TIMESTAMP(6) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_eway_bill_events_bill (company_id, eway_bill_id, attempted_at),
    KEY idx_eway_bill_events_outcome (company_id, outcome, attempted_at),
    CONSTRAINT fk_eway_bill_events_bill FOREIGN KEY (eway_bill_id) REFERENCES eway_bill (id)
        ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Every call made to an E-Way Bill provider, with masked payloads';
