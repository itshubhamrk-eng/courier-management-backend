-- A TBB (credit) booking whose customer has no rate yet for that lane is still booked, at zero
-- charges, and marked "Rate Not Setup" here. Once the customer's rate is added the server prices
-- it automatically and clears the mark. rate_not_set_since is when it was booked unpriced.
ALTER TABLE shipments
    ADD COLUMN rate_not_set BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN rate_not_set_since DATETIME(6) NULL;

CREATE INDEX idx_shipments_company_rate_not_set ON shipments (company_id, rate_not_set);

-- Report "Rate Not Setup" under Reports, ticked for every role that already holds Booking Report
-- (same ticks). Idempotent: an existing code is skipped, an existing grant is left alone.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, is_leaf,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), b.parent_id, 'rate-not-setup-report', 'Rate Not Setup',
       'price_change', '/reports/rate-not-setup', 'REPORT', TRUE,
       b.display_order + 5, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items b
WHERE b.code = 'booking-report' AND b.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'rate-not-setup-report');

INSERT INTO role_menu (id, company_id, role_id, menu_item_id, can_create, can_read, can_update, can_delete,
                       can_download, seeded, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), rm.company_id, rm.role_id, n.id, rm.can_create, rm.can_read,
       rm.can_update, rm.can_delete, rm.can_download, rm.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM role_menu rm
JOIN menu_items c ON c.id = rm.menu_item_id AND c.code = 'booking-report'
JOIN menu_items n ON n.code = 'rate-not-setup-report'
WHERE rm.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM role_menu x WHERE x.role_id = rm.role_id AND x.menu_item_id = n.id);
