-- =============================================================================
-- V184 — Shipment invoices (GST E-Way Bill Phase 1)
--
-- One row per consignor invoice a shipment carries. Until now a shipment held its
-- invoice(s) only as display text in shipments.invoice_number (Quick Booking joins several
-- as "INV-1 (₹5,000), INV-2 (₹3,000)") plus one shipments.invoice_value total, so several
-- invoices could never each get their own E-Way Bill. shipments.invoice_number and
-- invoice_value stay as they are (prints and lists read them); this table is the structured
-- source from Phase 1 on.
--
-- Backfill: a shipment whose invoice_number is a single plain number (no "(" from the
-- multi-invoice text, at most 50 characters) gets one row carrying its invoice_value.
-- Its date is unknown (NULL). Multi-invoice text is left unparsed.
-- =============================================================================

CREATE TABLE shipment_invoices (
    id         BINARY(16) NOT NULL,
    company_id BINARY(16) NOT NULL,
    shipment_id BINARY(16) NOT NULL,

    invoice_number VARCHAR(50)   NOT NULL,
    invoice_date   DATE          NULL,
    invoice_value  DECIMAL(19,4) NULL COMMENT 'Total invoice value as printed on the invoice',
    -- INVOICE | BILL_OF_SUPPLY | DELIVERY_CHALLAN | BILL_OF_ENTRY | CREDIT_NOTE | OTHERS
    document_type  VARCHAR(20)   NOT NULL DEFAULT 'INVOICE',
    sort_order     INT           NOT NULL DEFAULT 0,

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    KEY idx_shipment_invoices_shipment (company_id, shipment_id),
    KEY idx_shipment_invoices_number (company_id, invoice_number),
    CONSTRAINT fk_shipment_invoices_shipment FOREIGN KEY (shipment_id) REFERENCES shipments (id)
        ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Consignor invoices carried by a shipment, one row each';

INSERT INTO shipment_invoices (id, company_id, shipment_id, invoice_number, invoice_date, invoice_value,
                               document_type, sort_order, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), s.company_id, s.id, TRIM(s.invoice_number), NULL, s.invoice_value,
       'INVOICE', 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM shipments s
WHERE s.invoice_number IS NOT NULL
  AND TRIM(s.invoice_number) <> ''
  AND CHAR_LENGTH(TRIM(s.invoice_number)) <= 50
  AND s.invoice_number NOT LIKE '%(%';
