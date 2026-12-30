-- Hub managers generate a DRS at their own hub and close it out, as a branch manager does at
-- a branch. DefaultRoleCatalog now gives HUB_MANAGER the same eight DELIVERY_* codes as
-- BRANCH_MANAGER; a company's HUB_MANAGER role seeded before that lacks them, so Generate DRS,
-- Pending Delivery and Delivery are refused. Same shape as V132: grants the codes to every
-- active HUB_MANAGER role missing them. A grant deliberately removed (soft-deleted row) is left
-- alone: NOT EXISTS sees the row. Never creates a role.
INSERT INTO role_permissions
    (id, company_id, role_id, permission_id, permission_code, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), r.company_id, r.id, p.id, p.permission_code, NOW(6), NOW(6), 0, 0
FROM company_roles r
JOIN permissions p ON p.permission_code IN
     ('DELIVERY_READ', 'DELIVERY_SEARCH', 'DELIVERY_CREATE', 'DELIVERY_UPDATE',
      'DELIVERY_ASSIGN', 'DELIVERY_DISPATCH', 'DELIVERY_DELIVER', 'DELIVERY_UPLOAD')
    AND p.deleted = 0
WHERE r.role_code = 'HUB_MANAGER' AND r.deleted = 0 AND r.status = 'ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM role_permissions x
                  WHERE x.company_id = r.company_id AND x.role_id = r.id AND x.permission_id = p.id);
