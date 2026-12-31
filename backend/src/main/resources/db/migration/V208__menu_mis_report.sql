-- New top-level menu "MIS Report" (right after Reports in the sidebar) with one report in it,
-- MIS Report, so it can be ticked per role / user. Every role that already holds Booking Report
-- gets it with the same ticks, so it shows up wherever the Booking Report does without anyone
-- ticking it by hand. Idempotent: an existing code is skipped, an existing grant is left alone.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), NULL, 'mis-reports', 'MIS Report', 'table_chart', NULL, NULL,
       r.display_order + 1, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items r
WHERE r.code = 'reports' AND r.parent_id IS NULL AND r.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'mis-reports');

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, is_leaf,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'mis-report', 'MIS Report', 'table_chart',
       '/reports/mis', 'REPORT', TRUE,
       10, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p
WHERE p.code = 'mis-reports' AND p.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'mis-report');

INSERT INTO role_menu (id, company_id, role_id, menu_item_id, can_create, can_read, can_update, can_delete,
                       can_download, seeded, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), rm.company_id, rm.role_id, n.id, rm.can_create, rm.can_read,
       rm.can_update, rm.can_delete, rm.can_download, rm.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM role_menu rm
JOIN menu_items c ON c.id = rm.menu_item_id AND c.code = 'booking-report'
JOIN menu_items n ON n.code = 'mis-report'
WHERE rm.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM role_menu x WHERE x.role_id = rm.role_id AND x.menu_item_id = n.id);
