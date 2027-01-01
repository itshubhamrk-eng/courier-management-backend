-- =============================================================================
-- V213 — A hub's DRS belongs to the hub; find what a manifest carried
--
-- 1. A DRS made at a hub was saved with no branch, because its shipments have no
--    delivery branch, so DRS Report (filtered by branch) never listed it. New ones
--    save the hub; this fills the old ones with the place the parcel went out from.
-- 2. Receiving a parcel at a hub clears its manifest, so manifest totals are counted
--    from the timeline, which had no index by manifest.
-- =============================================================================

UPDATE delivery_assignment da
JOIN shipments s ON s.id = da.shipment_id AND s.company_id = da.company_id
SET da.delivery_branch_id = s.current_location_id
WHERE da.delivery_branch_id IS NULL
  AND s.current_location_id IS NOT NULL;

CREATE INDEX idx_shipment_status_history_manifest
    ON shipment_status_history (company_id, manifest_id, status, shipment_id);
