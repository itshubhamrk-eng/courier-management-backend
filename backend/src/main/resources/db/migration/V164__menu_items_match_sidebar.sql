-- The role menu screen reads menu_items; the sidebar reads navigation.config.ts. They had
-- drifted: old titles, a "Manifest" group the sidebar no longer has, menus with no page,
-- and sidebar menus missing here (so they could never be assigned). Line them up.

-- Titles as the sidebar shows them.
UPDATE menu_items SET title = 'Operations'                    WHERE code = 'operations';
UPDATE menu_items SET title = 'Shipment Search'               WHERE code = 'shipment-search';
UPDATE menu_items SET title = 'Track Shipment'                WHERE code = 'track';
UPDATE menu_items SET title = 'Manifest Creation'             WHERE code = 'manifest';
UPDATE menu_items SET title = 'Manifest Finalization'         WHERE code = 'dispatch';
UPDATE menu_items SET title = 'Manifest In Scan'              WHERE code = 'receive';
UPDATE menu_items SET title = 'Hub Manifest Creation'         WHERE code = 'hub-load-sheet';
UPDATE menu_items SET title = 'TBB Customer'                  WHERE code = 'business-customer';
UPDATE menu_items SET title = 'TBB Customer Booking'          WHERE code = 'business-booking';
UPDATE menu_items SET title = 'Manifest Finalization Report'  WHERE code = 'thc-report';

-- Manifest menus sit directly under Operations; Address Distance is top level.
UPDATE menu_items m JOIN (SELECT id FROM menu_items WHERE code = 'operations') p
   SET m.parent_id = p.id
 WHERE m.code IN ('manifest', 'dispatch', 'receive');
UPDATE menu_items SET parent_id = NULL WHERE code = 'address-distance';

-- Menus with no page behind them, and the now-empty Manifest group.
UPDATE menu_items SET is_active = FALSE
 WHERE code IN ('manifest-group', 'manifest-list', 'hub-wallet', 'invoice', 'payment');

-- Sidebar menus that could not be assigned.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), p.id, n.code, n.title, n.icon, n.route, n.module,
       0, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM (
    SELECT 'operations' parent, 'quick-booking' code, 'Quick Booking' title, 'bolt' icon,
           '/shipments/quick' route, 'SHIPMENT' module
    UNION ALL SELECT 'reports', 'operations-dashboard', 'Operations Dashboard', 'monitoring',
           '/reports/operations-dashboard', 'REPORT'
    UNION ALL SELECT 'reports', 'branch-operations-report', 'Branch Operations Report', 'table_view',
           '/reports/branch-operations', 'REPORT'
    UNION ALL SELECT 'reports', 'shipment-summary-report', 'Shipment Summary Report', 'list_alt',
           '/reports/shipment-summary', 'REPORT'
    UNION ALL SELECT 'pdp-management', 'pdp-dashboard', 'Dashboard', 'dashboard',
           '/pdp/dashboard', 'PDP'
) n
JOIN menu_items p ON p.code = n.parent
WHERE NOT EXISTS (SELECT 1 FROM menu_items x WHERE x.code = n.code);

-- Same order as the sidebar inside these groups.
UPDATE menu_items SET display_order = CASE code
    WHEN 'booking' THEN 10 WHEN 'quick-booking' THEN 20 WHEN 'business-booking' THEN 30
    WHEN 'shipment-search' THEN 40 WHEN 'track' THEN 50 WHEN 'manifest' THEN 60
    WHEN 'dispatch' THEN 70 WHEN 'receive' THEN 80 WHEN 'pending-delivery' THEN 90
    WHEN 'out-for-delivery' THEN 100 WHEN 'delivery' THEN 110 WHEN 'pod-review' THEN 120
    WHEN 'pod-company-upload' THEN 130 WHEN 'pod-bulk-upload' THEN 140
    WHEN 'operations-dashboard' THEN 10 WHEN 'branch-operations-report' THEN 20
    WHEN 'booking-report' THEN 30 WHEN 'shipment-summary-report' THEN 40
    WHEN 'delivery-report' THEN 50 WHEN 'commission-report' THEN 60
    WHEN 'commission-credit-report' THEN 70 WHEN 'drs-report' THEN 80 WHEN 'thc-report' THEN 90
    WHEN 'branch-reports' THEN 100 WHEN 'finance-reports' THEN 110
    WHEN 'vendor-audit-report' THEN 120 WHEN 'customer-report' THEN 130
    WHEN 'exception-report' THEN 140 WHEN 'cancelled-orders-report' THEN 150
    WHEN 'bulk-tracking-report' THEN 160
    WHEN 'pdp-dashboard' THEN 10 WHEN 'pdp-partners' THEN 20 WHEN 'pdp-rates' THEN 30
    WHEN 'pdp-pickups' THEN 40 WHEN 'pdp-my-rates' THEN 50 WHEN 'pdp-deliveries' THEN 60
    WHEN 'pdp-earnings' THEN 70 WHEN 'pdp-billing' THEN 80
    ELSE display_order END
WHERE code IN ('booking','quick-booking','business-booking','shipment-search','track','manifest',
    'dispatch','receive','pending-delivery','out-for-delivery','delivery','pod-review',
    'pod-company-upload','pod-bulk-upload','operations-dashboard','branch-operations-report',
    'booking-report','shipment-summary-report','delivery-report','commission-report',
    'commission-credit-report','drs-report','thc-report','branch-reports','finance-reports',
    'vendor-audit-report','customer-report','exception-report','cancelled-orders-report',
    'bulk-tracking-report','pdp-dashboard','pdp-partners','pdp-rates','pdp-pickups',
    'pdp-my-rates','pdp-deliveries','pdp-earnings','pdp-billing');
