-- Reports > Short Shipment Report gets its menu row (so it can be ticked per role / user), right
-- after Cancelled Orders. Every role that already holds Cancelled Orders gets it the same way, so
-- the new report shows up where its sibling reports do.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, is_leaf,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'short-shipment-report', 'Short Shipments', 'production_quantity_limits',
       '/reports/short-shipments', 'REPORT', TRUE,
       c.display_order + 1, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p
JOIN menu_items c ON c.code = 'cancelled-orders-report' AND c.deleted = FALSE
WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'short-shipment-report');

INSERT INTO role_menu (id, company_id, role_id, menu_item_id, can_create, can_read, can_update, can_delete,
                       can_download, seeded, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), rm.company_id, rm.role_id, n.id, rm.can_create, rm.can_read,
       rm.can_update, rm.can_delete, rm.can_download, rm.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM role_menu rm
JOIN menu_items c ON c.id = rm.menu_item_id AND c.code = 'cancelled-orders-report'
JOIN menu_items n ON n.code = 'short-shipment-report'
WHERE rm.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM role_menu x WHERE x.role_id = rm.role_id AND x.menu_item_id = n.id);
