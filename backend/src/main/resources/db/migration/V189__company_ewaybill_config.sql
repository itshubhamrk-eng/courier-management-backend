-- =============================================================================
-- V189 — Per-company E-Way Bill GSP configuration (Phase 1)
--
-- One row per company per GSTIN it generates E-Way Bills under (a company with branches in
-- several states holds several GSTINs). Replaces, in Phase 2, the single deployment-wide
-- app.ewaybill.gsp.* settings. Secrets are encrypted at rest with EncryptedStringConverter
-- (AES-256-GCM, SECRETS_ENCRYPTION_KEY), exactly as company_razorpay_config (V82) does, and
-- are never returned to a client. Nothing reads this table to call a GSP yet.
-- =============================================================================

CREATE TABLE company_ewaybill_config (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,

    gstin          VARCHAR(15)  NOT NULL,
    enabled        BOOLEAN      NOT NULL DEFAULT FALSE,
    -- SANDBOX | PRODUCTION
    mode           VARCHAR(12)  NOT NULL DEFAULT 'SANDBOX',
    gsp_provider   VARCHAR(50)  NULL COMMENT 'Which GSP this account is with; free text until one is chosen',
    transporter_id VARCHAR(15)  NULL COMMENT 'The company''s own transporter id (TRANSIN or GSTIN) for Part-B',
    api_username   VARCHAR(100) NULL,
    api_password_encrypted   VARCHAR(1000) NULL,
    client_id      VARCHAR(255) NULL,
    client_secret_encrypted  VARCHAR(1000) NULL,
    remarks        VARCHAR(500) NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_company_ewaybill_config_gstin (company_id, gstin)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Per-company, per-GSTIN E-Way Bill GSP account; secrets encrypted';
