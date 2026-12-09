-- Before the role-menu save fix (V165's commit), saving a role's menus kept only
-- create/read/update/delete of each module it touched, soft-deleting the rest. For the WALLET
-- module that removed WALLET_RECHARGE (and WALLET_SEARCH / WALLET_EXPORT), so a branch (CP)
-- manager still saw Branch Wallet but no Recharge button. This gives those codes back to every
-- role that can still see the wallet (holds WALLET_READ).

-- Revive a row the save soft-deleted: the role held the code before.
-- (MySQL cannot read the table it updates in a subquery, so the WALLET_READ check is a join
-- on a materialised derived table.)
UPDATE role_permissions rp
JOIN company_roles r ON r.id = rp.role_id AND r.deleted = 0
JOIN (SELECT DISTINCT role_id FROM role_permissions
      WHERE permission_code = 'WALLET_READ' AND deleted = 0) w ON w.role_id = rp.role_id
SET rp.deleted = 0, rp.deleted_at = NULL, rp.deleted_by = NULL, rp.updated_at = NOW(6)
WHERE rp.deleted = 1
  AND rp.permission_code IN ('WALLET_RECHARGE', 'WALLET_SEARCH', 'WALLET_EXPORT');

-- Add it to the built-in roles whose default set includes it, if they never had a row.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.deleted = 0 AND p.permission_code IN ('WALLET_RECHARGE', 'WALLET_SEARCH', 'WALLET_EXPORT')
WHERE r.deleted = 0
  AND r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'ACCOUNTS')
  AND EXISTS (SELECT 1 FROM role_permissions w
              WHERE w.role_id = r.id AND w.permission_code = 'WALLET_READ' AND w.deleted = 0)
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
