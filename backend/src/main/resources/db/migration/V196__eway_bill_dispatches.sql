-- =============================================================================
-- V196: vehicles dispatched but not yet written onto their E-Way Bills
--
-- One row per dispatch, written in the dispatch's own transaction and deleted once the vehicle is
-- on the bills. Normally it lives for a second; a row that stays means the server stopped in
-- between, and the recovery job finishes it.
-- =============================================================================

CREATE TABLE eway_bill_dispatches (
    id             BINARY(16)   NOT NULL,
    company_id     BINARY(16)   NOT NULL,
    from_branch_id BINARY(16)   NULL,
    vehicle_number VARCHAR(50)  NULL,
    transport_mode VARCHAR(30)  NULL,
    shipment_ids   MEDIUMTEXT   NOT NULL COMMENT 'Comma-separated UUIDs',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_eway_bill_dispatches_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Dispatched vehicles waiting to be written onto E-Way Bills';
