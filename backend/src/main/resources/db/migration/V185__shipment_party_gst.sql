-- =============================================================================
-- V185 — Consignor / consignee GST identity on the shipment (Phase 1)
--
-- Until now a party's GSTIN was typed only into the booking's E-Way Bill block and lived
-- only on eway_bill. The shipment now keeps both parties' GSTIN (or NULL = unregistered),
-- trade name, place and two-digit GST state code. state_code is resolved at booking from
-- the GSTIN, else from the pincode's state master (master_states.gst_state_code).
-- =============================================================================

ALTER TABLE shipments
    ADD COLUMN sender_gstin        VARCHAR(15)  NULL AFTER sender_contact,
    ADD COLUMN sender_trade_name   VARCHAR(150) NULL AFTER sender_gstin,
    ADD COLUMN sender_place        VARCHAR(100) NULL AFTER sender_trade_name,
    ADD COLUMN sender_state_code   VARCHAR(2)   NULL AFTER sender_place,
    ADD COLUMN receiver_gstin      VARCHAR(15)  NULL AFTER receiver_contact,
    ADD COLUMN receiver_trade_name VARCHAR(150) NULL AFTER receiver_gstin,
    ADD COLUMN receiver_place      VARCHAR(100) NULL AFTER receiver_trade_name,
    ADD COLUMN receiver_state_code VARCHAR(2)   NULL AFTER receiver_place,
    ADD KEY idx_shipments_sender_gstin (company_id, sender_gstin),
    ADD KEY idx_shipments_receiver_gstin (company_id, receiver_gstin);
