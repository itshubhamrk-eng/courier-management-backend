-- =============================================================================
-- V188 — Goods lines on an E-Way Bill, as issued (Phase 1)
--
-- A snapshot, not a join back to shipment_items: an E-Way Bill is a legal document as
-- issued, and a later shipment edit must not rewrite what was declared (same reasoning V68
-- gives for the party snapshot).
-- =============================================================================

CREATE TABLE eway_bill_items (
    id           BINARY(16) NOT NULL,
    company_id   BINARY(16) NOT NULL,
    eway_bill_id BINARY(16) NOT NULL,

    line_number   INT           NOT NULL,
    product_name  VARCHAR(150)  NOT NULL,
    hsn_code      VARCHAR(8)    NULL,
    quantity      DECIMAL(15,3) NULL,
    quantity_unit VARCHAR(3)    NULL,
    taxable_value DECIMAL(19,4) NULL,
    cgst_rate     DECIMAL(7,3)  NULL,
    sgst_rate     DECIMAL(7,3)  NULL,
    igst_rate     DECIMAL(7,3)  NULL,
    cess_rate     DECIMAL(7,3)  NULL,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_eway_bill_items_bill (company_id, eway_bill_id, line_number),
    CONSTRAINT fk_eway_bill_items_bill FOREIGN KEY (eway_bill_id) REFERENCES eway_bill (id)
        ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Goods lines of an E-Way Bill, snapshotted when its Part-A data is set';
