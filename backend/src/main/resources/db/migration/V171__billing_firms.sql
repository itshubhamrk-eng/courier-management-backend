-- =============================================================================
-- V171 — Billing firms: one courier business billing under more than one legal firm.
--
-- The Company Profile stays the default firm (its name / GSTIN, invoice series BIyymm-0001).
-- Each extra firm has its own name, GSTIN, address and invoice prefix (series <PREFIX>yymm-0001,
-- counted per firm). The firm is picked when a TBB invoice is generated; the invoice keeps a
-- snapshot of the firm so reprints never change. NULL billing_firm_id = Company Profile.
-- =============================================================================

CREATE TABLE billing_firms (
    id             BINARY(16)   NOT NULL,
    company_id     BINARY(16)   NOT NULL,
    firm_name      VARCHAR(200) NOT NULL,
    gst_number     VARCHAR(15)  NULL,
    address        VARCHAR(500) NULL,
    mobile         VARCHAR(20)  NULL,
    email          VARCHAR(255) NULL,
    invoice_prefix VARCHAR(6)   NOT NULL,
    active         BOOLEAN      NOT NULL DEFAULT TRUE,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_bfirm_company_prefix (company_id, invoice_prefix),
    KEY idx_bfirm_company_active (company_id, active)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Extra legal firms a company bills TBB invoices under';

ALTER TABLE customer_invoices
    ADD COLUMN billing_firm_id BINARY(16)   NULL AFTER customer_id,
    ADD COLUMN firm_name       VARCHAR(200) NULL AFTER billing_firm_id,
    ADD COLUMN firm_gstin      VARCHAR(15)  NULL AFTER firm_name,
    ADD COLUMN firm_address    VARCHAR(500) NULL AFTER firm_gstin,
    ADD COLUMN firm_contact    VARCHAR(300) NULL AFTER firm_address,
    ADD KEY idx_cinv_company_firm (company_id, billing_firm_id);
