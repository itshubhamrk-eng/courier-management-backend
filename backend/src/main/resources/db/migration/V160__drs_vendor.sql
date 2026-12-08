-- Optional vendor (pickup/delivery partner branch) a DRS is handed to.
ALTER TABLE delivery_assignment ADD COLUMN vendor_id BINARY(16) NULL;
