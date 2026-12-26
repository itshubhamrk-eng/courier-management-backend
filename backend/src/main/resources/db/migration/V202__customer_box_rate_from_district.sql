-- =============================================================================
-- V202 — Customer box rates are From district -> To district
--
-- A box rate row is now customer + From district + To district (district_id).
-- One live row per customer + From + To, enforced in the service. Rows saved
-- before this change keep from_district_id NULL: they are listed as
-- "From: not set" and never price a booking (= NULL matches nothing).
-- =============================================================================

ALTER TABLE customer_box_rates
    ADD COLUMN from_district_id BINARY(16) NULL AFTER customer_id;

ALTER TABLE customer_box_rates
    DROP INDEX idx_customer_box_rates_lookup,
    ADD KEY idx_customer_box_rates_lookup (company_id, customer_id, from_district_id, district_id);
