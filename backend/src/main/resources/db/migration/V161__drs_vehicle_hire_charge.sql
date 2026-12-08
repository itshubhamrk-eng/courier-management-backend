-- Hire charge agreed for the (hired) vehicle of a DRS, stamped on every row of that DRS.
ALTER TABLE delivery_assignment ADD COLUMN hire_charge DECIMAL(12, 2) NULL;
