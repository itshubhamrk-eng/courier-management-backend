-- E-Way Bill becomes mandatory above Rs 49,000 instead of Rs 50,000. Companies still on the old
-- default move to the new one; a company that set its own limit keeps it. The limit is now
-- editable on Settings > Shipment ("E-Way Bill mandatory above").
ALTER TABLE company_settings_config
    ALTER COLUMN eway_bill_mandatory_value SET DEFAULT 49000.0000;

UPDATE company_settings_config
SET eway_bill_mandatory_value = 49000.0000
WHERE eway_bill_mandatory_value = 50000.0000;
