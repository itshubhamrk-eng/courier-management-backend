-- Hub "Book on behalf of": the hub that booked a shipment for another branch. The branch named in
-- booking_branch_id pays, prices and earns as if it had booked it; the parcel itself is at this hub.
-- Null for every ordinary booking.
ALTER TABLE shipments
    ADD COLUMN booked_by_branch_id BINARY(16) NULL,
    ADD INDEX idx_shipments_booked_by (company_id, booked_by_branch_id);
