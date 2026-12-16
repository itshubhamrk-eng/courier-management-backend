-- One shipment can carry several consignor invoices; Quick Booking saves them together as
-- "INV-1 (₹5,000), INV-2 (₹3,000)", which outgrows the original 50 characters.
ALTER TABLE shipments MODIFY COLUMN invoice_number VARCHAR(500) NULL;
