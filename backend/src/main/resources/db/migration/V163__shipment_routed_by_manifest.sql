-- A manifest gives a shipment with no destination yet its next stop and delivery branch. Taking the
-- shipment off again left that destination behind, so it could not go on a manifest to anywhere else.
-- This remembers which manifest set it, so removing the shipment can undo exactly that. A stop that
-- was already there (a crossing hop) has no value here and is kept. Existing rows stay null.
ALTER TABLE shipments ADD COLUMN routed_by_manifest_id BINARY(16) NULL;
