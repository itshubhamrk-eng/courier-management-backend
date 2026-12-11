-- DOD/COD Ch.: typed at booking (Consignment Booking's Charges Summary), GST-free like the
-- Appointment Delivery charge, added straight into the net amount.
ALTER TABLE shipment_charges
    ADD COLUMN dod_cod_charge DECIMAL(19,4) NOT NULL DEFAULT 0 AFTER appointment_delivery_charge;
