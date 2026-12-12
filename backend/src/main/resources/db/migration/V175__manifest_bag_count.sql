-- Bags a manifest travels in: typed on Manifest Dispatch, printed on the manifest sheet.
ALTER TABLE manifests
    ADD COLUMN bag_count INT NULL AFTER hire_charge;
