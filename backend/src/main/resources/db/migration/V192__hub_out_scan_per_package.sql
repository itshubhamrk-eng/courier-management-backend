-- Hub Out Scan counts packages, not shipments: one row per package label scanned, so a
-- 2-package shipment is out-scanned only once both of its labels have been scanned.
-- Existing rows were whole-shipment scans; they become package 1.
ALTER TABLE hub_out_scans
    ADD COLUMN package_no INT NOT NULL DEFAULT 1 AFTER shipment_id;

ALTER TABLE hub_out_scans
    ADD UNIQUE KEY uk_hub_out_scans_manifest_package (company_id, manifest_id, shipment_id, package_no);

ALTER TABLE hub_out_scans
    DROP INDEX uk_hub_out_scans_manifest_shipment;
