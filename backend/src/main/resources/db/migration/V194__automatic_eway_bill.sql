-- =============================================================================
-- V194 — Automatic E-Way Bill (Part-A at booking, Part-B at dispatch)
--
-- eway_bill: what dispatch asked for (kept even when Part-A is not done yet), when the next
-- automatic retry is due, and whether the bill came from a GSP sandbox.
-- company_ewaybill_config: a GSP account whose login was refused is blocked until it is saved again.
-- eway_bill_consignors: customers who authorised the company to raise Part-A for them.
-- Every new column is nullable or defaulted, so existing rows need no backfill.
-- =============================================================================

ALTER TABLE eway_bill
    ADD COLUMN part_b_wanted            BOOLEAN      NOT NULL DEFAULT FALSE
        COMMENT 'Dispatch has asked for the vehicle to be sent and it has not been yet',
    ADD COLUMN dispatch_branch_id       BINARY(16)   NULL COMMENT 'Branch the vehicle leaves from',
    ADD COLUMN dispatch_from_place      VARCHAR(100) NULL COMMENT 'City the vehicle leaves from',
    ADD COLUMN dispatch_from_state_code VARCHAR(2)   NULL COMMENT 'GST state code the vehicle leaves from',
    ADD COLUMN next_retry_at            TIMESTAMP(6) NULL COMMENT 'When the automatic retry is due; null = a person decides',
    ADD COLUMN first_failed_at          TIMESTAMP(6) NULL,
    ADD COLUMN auto_retries             INT          NOT NULL DEFAULT 0,
    ADD COLUMN test_bill                BOOLEAN      NOT NULL DEFAULT FALSE
        COMMENT 'Raised through a sandbox account: not a legal E-Way Bill';

CREATE INDEX idx_eway_bill_retry ON eway_bill (status, next_retry_at);

ALTER TABLE company_ewaybill_config
    ADD COLUMN blocked_at     TIMESTAMP(6) NULL COMMENT 'The GSP refused the login; no calls until the account is saved again',
    ADD COLUMN blocked_reason VARCHAR(500) NULL;

CREATE TABLE eway_bill_consignors (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    gstin             VARCHAR(15)  NOT NULL,
    name              VARCHAR(150) NOT NULL,
    authorised        BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'Customer authorised us in writing to raise Part-A',
    authorised_on     DATE         NULL,
    authorised_note   VARCHAR(500) NULL,
    e_invoice_enabled BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'Tax-invoice bills must come from the customer''s e-invoice',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_eway_bill_consignors_gstin (company_id, gstin)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Customers per company: may Ambox raise their E-Way Bills';
