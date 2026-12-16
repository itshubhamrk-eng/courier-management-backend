-- Hub Operations > Manifest Dispatch out-scans every shipment (HUB_OUT_SCAN) and then dispatches
-- the manifest (MANIFEST_DISPATCH). Ticking its menu granted neither, so its Dispatch button
-- answered "You do not have permission to perform this action". Saving a role now grants both
-- with the menu; this gives them to every role that already holds the menu.

-- Revive a row a menu save soft-deleted (it still holds the unique key)...
UPDATE role_permissions rp
JOIN company_roles r ON r.id = rp.role_id AND r.deleted = 0
JOIN role_menu rm ON rm.role_id = r.id AND rm.can_read = 1
JOIN menu_items m ON m.id = rm.menu_item_id AND m.code = 'hub-manifest-dispatch'
SET rp.deleted = 0, rp.deleted_at = NULL, rp.deleted_by = NULL, rp.updated_at = NOW(6)
WHERE rp.deleted = 1
  AND rp.permission_code IN ('MANIFEST_DISPATCH', 'HUB_OUT_SCAN');

-- ...or add it when the role never had one.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN role_menu rm ON rm.role_id = r.id AND rm.can_read = 1
JOIN menu_items m ON m.id = rm.menu_item_id AND m.code = 'hub-manifest-dispatch'
JOIN permissions p ON p.deleted = 0 AND p.permission_code IN ('MANIFEST_DISPATCH', 'HUB_OUT_SCAN')
WHERE r.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
