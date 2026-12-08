-- A vehicle added on the spot at Manifest Finalization is a hired vehicle (not own fleet), and the
-- hire charge agreed for that trip is stored on the manifest.
ALTER TABLE vehicles ADD COLUMN hired TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE manifests ADD COLUMN hire_charge DECIMAL(12, 2) NULL;
