-- Saving a role's menus rewrote the role's permissions keeping only create/read/update/delete,
-- so it removed MANIFEST_DISPATCH and MANIFEST_RECEIVE (soft-deleting the rows). Manifest
-- Finalization and Manifest In Scan then answered "You do not have permission". Saving no longer
-- does that; this gives the codes back to every role holding the matching menu.

-- Revive a row the save soft-deleted (it still holds the unique key)...
UPDATE role_permissions rp
JOIN company_roles r ON r.id = rp.role_id AND r.deleted = 0
JOIN role_menu rm ON rm.role_id = r.id AND rm.can_read = 1
JOIN menu_items m ON m.id = rm.menu_item_id
SET rp.deleted = 0, rp.deleted_at = NULL, rp.deleted_by = NULL, rp.updated_at = NOW(6)
WHERE rp.deleted = 1
  AND ((m.code = 'dispatch' AND rp.permission_code = 'MANIFEST_DISPATCH')
    OR (m.code = 'receive' AND rp.permission_code = 'MANIFEST_RECEIVE'));

-- ...or add it when the role never had one.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN role_menu rm ON rm.role_id = r.id AND rm.can_read = 1
JOIN menu_items m ON m.id = rm.menu_item_id AND m.code IN ('dispatch', 'receive')
JOIN permissions p ON p.deleted = 0
    AND p.permission_code = CASE m.code WHEN 'dispatch' THEN 'MANIFEST_DISPATCH' ELSE 'MANIFEST_RECEIVE' END
WHERE r.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
