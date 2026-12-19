-- =============================================================================
-- V183 — Parent customer for business customers
--
-- A business customer may belong to one parent business customer (a head office over its
-- depots). One level only; both rules are enforced in CustomerServiceImpl. Reports filter by
-- parent through this link at query time: shipments carry no copy of it, and rates are not
-- affected.
-- =============================================================================

ALTER TABLE customers
    ADD COLUMN parent_customer_id BINARY(16) NULL AFTER customer_type,
    ADD KEY idx_customers_parent (company_id, parent_customer_id),
    ADD CONSTRAINT fk_customers_parent FOREIGN KEY (parent_customer_id) REFERENCES customers (id)
        ON DELETE RESTRICT;
