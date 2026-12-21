-- Reports > E-Way Bill Monitor gets its menu row (so it can be ticked per role / user), right
-- after Short Shipments. Every role that already holds Short Shipments gets it the same way.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, is_leaf,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'eway-bill-monitor', 'E-Way Bill Monitor', 'receipt_long',
       '/reports/eway-bills', 'REPORT', TRUE,
       c.display_order + 1, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p
JOIN menu_items c ON c.code = 'short-shipment-report' AND c.deleted = FALSE
WHERE p.code = 'reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'eway-bill-monitor');

INSERT INTO role_menu (id, company_id, role_id, menu_item_id, can_create, can_read, can_update, can_delete,
                       can_download, seeded, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), rm.company_id, rm.role_id, n.id, rm.can_create, rm.can_read,
       rm.can_update, rm.can_delete, rm.can_download, rm.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM role_menu rm
JOIN menu_items c ON c.id = rm.menu_item_id AND c.code = 'short-shipment-report'
JOIN menu_items n ON n.code = 'eway-bill-monitor'
WHERE rm.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM role_menu x WHERE x.role_id = rm.role_id AND x.menu_item_id = n.id);
