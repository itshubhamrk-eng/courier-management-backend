-- =============================================================================
-- V205 — Charge waivers
--
-- A company's charges apply to every booking. A row here leaves one charge off
-- the bookings made at one branch. No unique key: rows are soft-deleted and
-- kept, so "one live row per branch + charge" is enforced in the service.
-- =============================================================================

CREATE TABLE charge_waivers (
    id          BINARY(16) NOT NULL,
    company_id  BINARY(16) NOT NULL,

    branch_id   BINARY(16) NOT NULL,
    charge_id   BINARY(16) NOT NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_charge_waivers_branch (company_id, branch_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Charges not applied to bookings made at a branch';
