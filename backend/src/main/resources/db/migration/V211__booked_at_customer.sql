-- Booked at Customer: a hub booking taken at the customer's premises waits until the hub scans it in.
ALTER TABLE shipments
    ADD COLUMN booked_at VARCHAR(10) NOT NULL DEFAULT 'HUB',
    ADD COLUMN pickup_received_at TIMESTAMP(6) NULL,
    ADD INDEX idx_shipments_awaiting_pickup (company_id, booking_branch_id, booked_at, status);

-- A "Pickup to my hub" manifest, and the name printed as its "from".
ALTER TABLE manifests
    ADD COLUMN pickup_to_hub BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN pickup_from_name VARCHAR(500) NULL;
