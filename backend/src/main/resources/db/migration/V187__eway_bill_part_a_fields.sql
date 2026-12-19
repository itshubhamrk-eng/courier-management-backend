-- =============================================================================
-- V187 — Fuller Part-A snapshot on eway_bill (Phase 1)
--
-- Adds what Form GST EWB-01 Part-A states and V68's snapshot did not carry: supply /
-- sub-supply / transaction type, both parties' trade name, place and state code (and the
-- "actual" dispatch / delivery states), value break-up, and which shipment invoice (V183)
-- the bill is for. Transport-document fields are added now so Part-B work in Phase 2 needs
-- no further migration. All nullable; existing rows keep their V68 snapshot.
-- =============================================================================

ALTER TABLE eway_bill
    ADD COLUMN invoice_id              BINARY(16)    NULL AFTER shipment_id,
    ADD COLUMN supply_type             VARCHAR(10)   NULL COMMENT 'OUTWARD | INWARD' AFTER document_date,
    ADD COLUMN sub_supply_type         VARCHAR(30)   NULL AFTER supply_type,
    ADD COLUMN transaction_type        VARCHAR(30)   NULL AFTER sub_supply_type,
    ADD COLUMN consignor_trade_name    VARCHAR(150)  NULL AFTER consignor_name,
    ADD COLUMN consignor_place         VARCHAR(100)  NULL AFTER consignor_pincode,
    ADD COLUMN consignor_state_code    VARCHAR(2)    NULL AFTER consignor_place,
    ADD COLUMN actual_from_state_code  VARCHAR(2)    NULL AFTER consignor_state_code,
    ADD COLUMN consignee_trade_name    VARCHAR(150)  NULL AFTER consignee_name,
    ADD COLUMN consignee_place         VARCHAR(100)  NULL AFTER consignee_pincode,
    ADD COLUMN consignee_state_code    VARCHAR(2)    NULL AFTER consignee_place,
    ADD COLUMN actual_to_state_code    VARCHAR(2)    NULL AFTER consignee_state_code,
    ADD COLUMN taxable_value           DECIMAL(19,4) NULL AFTER invoice_value,
    ADD COLUMN cgst_amount             DECIMAL(19,4) NULL AFTER taxable_value,
    ADD COLUMN sgst_amount             DECIMAL(19,4) NULL AFTER cgst_amount,
    ADD COLUMN igst_amount             DECIMAL(19,4) NULL AFTER sgst_amount,
    ADD COLUMN cess_amount             DECIMAL(19,4) NULL AFTER igst_amount,
    ADD COLUMN transporter_name        VARCHAR(150)  NULL AFTER transporter_id,
    ADD COLUMN transport_doc_number    VARCHAR(30)   NULL AFTER transport_mode,
    ADD COLUMN transport_doc_date      DATE          NULL AFTER transport_doc_number,
    ADD COLUMN vehicle_type            VARCHAR(20)   NULL COMMENT 'REGULAR | OVER_DIMENSIONAL_CARGO' AFTER vehicle_number,
    ADD KEY idx_eway_bill_invoice (company_id, invoice_id),
    ADD KEY idx_eway_bill_validity (company_id, status, valid_until);
