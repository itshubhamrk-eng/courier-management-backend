-- Consignment Booking: the head-office booking screen (old one-page layout). A sidebar menu,
-- so it must exist here too or it cannot be ticked on the role menu screen.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, 'consignment-booking', 'Consignment Booking',
       'post_add', '/shipments/consignment', 'SHIPMENT',
       15, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items p
WHERE p.code = 'operations'
  AND NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = 'consignment-booking');
