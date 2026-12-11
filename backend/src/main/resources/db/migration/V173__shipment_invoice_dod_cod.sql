-- Consignment Booking's "Invoice & Instructions" (as on the old screen): the consignor's
-- invoice number, kept on the shipment itself (an E-Way Bill keeps its own copy), and two
-- free-text notes, DOD and COD, typed by the booking desk.
ALTER TABLE shipments
    ADD COLUMN invoice_number VARCHAR(50) NULL AFTER invoice_value,
    ADD COLUMN dod_text VARCHAR(500) NULL AFTER remarks,
    ADD COLUMN cod_text VARCHAR(500) NULL AFTER dod_text;
