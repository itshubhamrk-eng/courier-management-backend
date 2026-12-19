-- =============================================================================
-- V184 — Item-level GST data for E-Way Bills (Phase 1)
--
-- An E-Way Bill states, per goods line: HSN code, quantity with its unit (GST UQC),
-- taxable value and the tax rates. All nullable: a shipment below the E-Way Bill threshold,
-- or one whose consignor already made the E-Way Bill, needs none of it.
-- invoice_id ties the line to one of the shipment's invoices (V183) when it has several.
-- =============================================================================

ALTER TABLE shipment_items
    ADD COLUMN invoice_id     BINARY(16)    NULL AFTER shipment_id,
    ADD COLUMN hsn_code       VARCHAR(8)    NULL AFTER item_name,
    ADD COLUMN quantity_unit  VARCHAR(3)    NULL COMMENT 'GST UQC, e.g. NOS, KGS, BOX' AFTER quantity,
    ADD COLUMN taxable_value  DECIMAL(19,4) NULL AFTER declared_value,
    ADD COLUMN cgst_rate      DECIMAL(7,3)  NULL AFTER taxable_value,
    ADD COLUMN sgst_rate      DECIMAL(7,3)  NULL AFTER cgst_rate,
    ADD COLUMN igst_rate      DECIMAL(7,3)  NULL AFTER sgst_rate,
    ADD COLUMN cess_rate      DECIMAL(7,3)  NULL AFTER igst_rate,
    ADD KEY idx_shipment_items_invoice (company_id, invoice_id);
