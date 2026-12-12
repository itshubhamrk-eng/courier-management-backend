-- Consignment Booking moves from Operations to Hub Operations (hub managers book there too),
-- right after the hub Dashboard. Manifest Dispatch (Hub Operations) gets its menu row so it can
-- be ticked on the role menu screen, right after Manifest Creation.

-- 1. Make room after the Dashboard and move Consignment Booking there.
UPDATE menu_items c
    JOIN menu_items p ON p.id = c.parent_id AND p.code = 'hub-operations'
    JOIN menu_items d ON d.code = 'hub-dashboard'
SET c.display_order = c.display_order + 1
WHERE c.display_order > d.display_order;

UPDATE menu_items c
    JOIN menu_items p ON p.code = 'hub-operations'
    JOIN menu_items d ON d.code = 'hub-dashboard'
SET c.parent_id = p.id, c.display_order = d.display_order + 1,
    c.updated_at = UTC_TIMESTAMP(6), c.version = c.version + 1
WHERE c.code = 'consignment-booking';

-- 2. Make room after Manifest Creation and add Manifest Dispatch there.
UPDATE menu_items c
    JOIN menu_items p ON p.id = c.parent_id AND p.code = 'hub-operations'
    JOIN menu_items l ON l.code = 'hub-load-sheet'
SET c.display_order = c.display_order + 1
WHERE c.display_order > l.display_order
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'hub-manifest-dispatch');

INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'hub-manifest-dispatch', 'Manifest Dispatch',
       'local_shipping', '/hub-operations/manifest-dispatch', 'MANIFEST',
       l.display_order + 1, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p
    JOIN menu_items l ON l.code = 'hub-load-sheet'
WHERE p.code = 'hub-operations'
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'hub-manifest-dispatch');
