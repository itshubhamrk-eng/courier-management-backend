-- =============================================================================
-- V206 — Index the shipment timeline by branch and time
--
-- Hub Reports' "Shipments Received at Hub" and the Hub Dashboard's "Today's
-- Inbound" read the timeline by company + branch + changed_at. The only index
-- so far is per shipment, so those reads scanned the company's whole history.
-- =============================================================================

CREATE INDEX idx_shipment_status_history_branch
    ON shipment_status_history (company_id, branch_id, changed_at);
