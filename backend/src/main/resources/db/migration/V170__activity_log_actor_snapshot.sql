-- Who did it, as they were at that moment: the person's name and branch (or hub) are stamped
-- on each record-level activity row (shipment, manifest, DRS) when it is written, so a
-- shipment's History keeps showing the branch the user worked at then, even after they move.
-- Older rows stay NULL and are resolved from the user's current details when read.
ALTER TABLE activity_logs
    ADD COLUMN actor_name VARCHAR(150) NULL AFTER username,
    ADD COLUMN actor_branch VARCHAR(200) NULL AFTER actor_name;
