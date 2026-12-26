-- =============================================================================
-- V201 — Customer box rates
--
-- A customer is priced either per kg (every existing customer) or per box.
-- Per-box customers have their own rate per destination District, with the same
-- ODA rule as District Level Freight. No unique key: rows are soft-deleted and
-- kept, so "one live row per customer + district" is enforced in the service.
-- =============================================================================

ALTER TABLE customers
    ADD COLUMN rate_type VARCHAR(10) NOT NULL DEFAULT 'PER_KG';

CREATE TABLE customer_box_rates (
    id          BINARY(16) NOT NULL,
    company_id  BINARY(16) NOT NULL,

    customer_id BINARY(16) NOT NULL,
    district_id BINARY(16) NOT NULL,

    rate_per_box DECIMAL(12,4) NOT NULL,

    oda_applicable BIT NOT NULL DEFAULT 1,
    oda_charge     DECIMAL(12,4) NOT NULL DEFAULT 250.0000,

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_customer_box_rates_lookup (company_id, customer_id, district_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Per-box rate per customer and destination District, with ODA';
