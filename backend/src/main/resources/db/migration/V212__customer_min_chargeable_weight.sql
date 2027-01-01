-- Minimum chargeable weight per business customer. When set, it replaces the company's
-- default minimum chargeable weight (company settings) on this customer's bookings,
-- edits and re-rates; it can be lower or higher than the company default.
-- NULL keeps the company default. Existing shipments are not repriced.
ALTER TABLE customers ADD COLUMN min_chargeable_weight_kg DECIMAL(12,3) NULL;
