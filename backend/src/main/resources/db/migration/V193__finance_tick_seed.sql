-- Finance moves to permission ticks. This migration sets the ticks so that, the moment the
-- switch happens, every role and user can do exactly what they can do today on these menus:
--   branch-wallet           Read = view, Create = recharge, Update = manual credit / debit,
--                           Download = receipts
--   wallet-transactions     Read = view, Download = CSV export
--   topup-requests          Read = list, Create = raise a request, Update = approve / reject
--   wallet-recharge-report  Read = view, Update = re-check an attempt, Download = export
--   finance-reports         Read = view, Download = export
--
-- "Today" means what the server and the sidebar really allow (FinanceAccessBaselineTest):
--   see menu         : the role's assigned menus when it has any; otherwise the built-in rule
--                      (wallet, transactions, top-ups: company admin / finance user / branch
--                      manager / accounts with WALLET_READ; recharge report: company admin /
--                      finance user / branch manager with WALLET_READ; finance report: company
--                      admin / finance user / accounts with REPORT_READ)
--   recharge         : WALLET_RECHARGE
--   top-up list/raise: company admin or branch manager (server rule)
--   approve, credit, debit: company admin only, and admins hold every tick anyway
--   re-check, export : whoever sees the screen
--
-- A Create / Update box that said something the system did not do (for example Update on
-- Branch Wallet for a role that could never credit) is recorded in tick_switch_report and then
-- set to what really happens, so switching over hands nobody new powers.

DROP TABLE IF EXISTS tmp_fin_user_menu;
DROP TABLE IF EXISTS tmp_fin_user;
DROP TABLE IF EXISTS tmp_fin_role_menu;
DROP TABLE IF EXISTS tmp_fin_role;

UPDATE menu_items SET is_leaf = TRUE
WHERE code IN ('branch-wallet', 'wallet-transactions', 'topup-requests', 'wallet-recharge-report', 'finance-reports');


-- --- roles ---------------------------------------------------------------------------

CREATE TABLE tmp_fin_role (
    role_id     BINARY(16) NOT NULL PRIMARY KEY,
    company_id  BINARY(16) NOT NULL,
    role_code   VARCHAR(50) NOT NULL,
    built_in    BOOLEAN NOT NULL,
    assigned    BOOLEAN NOT NULL,
    p_wallet    BOOLEAN NOT NULL,
    p_recharge  BOOLEAN NOT NULL,
    p_report    BOOLEAN NOT NULL
);

INSERT INTO tmp_fin_role
SELECT r.id, r.company_id, r.role_code,
       r.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER',
                       'BOOKING_OPERATOR', 'DELIVERY_OPERATOR', 'ACCOUNTS', 'FINANCE_USER',
                       'CUSTOMER_SERVICE', 'VIEWER'),
       EXISTS (SELECT 1 FROM role_menu m WHERE m.role_id = r.id AND m.deleted = FALSE AND m.can_read = TRUE
               AND m.seeded = FALSE),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'WALLET_READ'),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'WALLET_RECHARGE'),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'REPORT_READ')
FROM company_roles r
WHERE r.deleted = FALSE;

CREATE TABLE tmp_fin_role_menu (
    role_id      BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    menu_item_id BINARY(16)   NOT NULL,
    menu_code    VARCHAR(100) NOT NULL,
    had_row      BOOLEAN NOT NULL,
    old_r        BOOLEAN NOT NULL,
    old_c        BOOLEAN NOT NULL,
    old_u        BOOLEAN NOT NULL,
    r  BOOLEAN NOT NULL,
    c  BOOLEAN NOT NULL,
    u  BOOLEAN NOT NULL,
    dl BOOLEAN NOT NULL,
    seeded BOOLEAN NOT NULL,
    PRIMARY KEY (role_id, menu_item_id)
);

INSERT INTO tmp_fin_role_menu
SELECT t.role_id, t.company_id, m.id, m.code,
       e.id IS NOT NULL, COALESCE(e.can_read, FALSE), COALESCE(e.can_create, FALSE), COALESCE(e.can_update, FALSE),
       -- Read (shown in the sidebar)
       CASE
           WHEN t.assigned THEN COALESCE(e.can_read, FALSE)
           WHEN NOT t.built_in THEN FALSE
           WHEN m.code IN ('branch-wallet', 'wallet-transactions', 'topup-requests') THEN
               t.p_wallet AND t.role_code IN ('COMPANY_ADMIN', 'FINANCE_USER', 'BRANCH_MANAGER', 'ACCOUNTS')
           WHEN m.code = 'wallet-recharge-report' THEN
               t.p_wallet AND t.role_code IN ('COMPANY_ADMIN', 'FINANCE_USER', 'BRANCH_MANAGER')
           ELSE t.p_report AND t.role_code IN ('COMPANY_ADMIN', 'FINANCE_USER', 'ACCOUNTS')
       END,
       FALSE, FALSE, FALSE,
       NOT t.assigned
FROM tmp_fin_role t
JOIN menu_items m ON m.deleted = FALSE
     AND m.code IN ('branch-wallet', 'wallet-transactions', 'topup-requests', 'wallet-recharge-report', 'finance-reports')
LEFT JOIN role_menu e ON e.role_id = t.role_id AND e.menu_item_id = m.id AND e.deleted = FALSE;

-- The top-up list is the server's: company admin and branch manager only.
UPDATE tmp_fin_role_menu s JOIN tmp_fin_role t ON t.role_id = s.role_id
SET s.r = FALSE
WHERE s.menu_code = 'topup-requests' AND t.role_code NOT IN ('COMPANY_ADMIN', 'BRANCH_MANAGER');

-- Create: recharge on the wallet; raising a top-up for a branch manager who sees the wallet.
UPDATE tmp_fin_role_menu s JOIN tmp_fin_role t ON t.role_id = s.role_id
SET s.c = TRUE
WHERE s.menu_code = 'branch-wallet' AND s.r AND t.p_recharge;

UPDATE tmp_fin_role_menu s JOIN tmp_fin_role t ON t.role_id = s.role_id
SET s.c = TRUE
WHERE s.menu_code = 'topup-requests' AND s.r AND t.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER');

-- Re-check on the recharge report, and every export: whoever sees the screen.
UPDATE tmp_fin_role_menu SET u = TRUE WHERE menu_code = 'wallet-recharge-report' AND r;
UPDATE tmp_fin_role_menu SET dl = TRUE WHERE menu_code <> 'topup-requests' AND r;

-- Role boxes that said something different from what really happened (Read: only the top-up
-- list, which the server refused to anyone but a company admin or branch manager).
INSERT INTO tick_switch_report (company_id, role_id, user_id, menu_code, action, module, stored_value, real_value, created_at)
SELECT company_id, role_id, NULL, menu_code, 'READ', 'FINANCE', old_r, r, UTC_TIMESTAMP(6)
FROM tmp_fin_role_menu WHERE had_row AND old_r <> r
UNION ALL
SELECT company_id, role_id, NULL, menu_code, 'CREATE', 'FINANCE', old_c, c, UTC_TIMESTAMP(6)
FROM tmp_fin_role_menu WHERE had_row AND old_c <> c
UNION ALL
SELECT company_id, role_id, NULL, menu_code, 'UPDATE', 'FINANCE', old_u, u, UTC_TIMESTAMP(6)
FROM tmp_fin_role_menu WHERE had_row AND old_u <> u;

INSERT INTO role_menu (id, company_id, role_id, menu_item_id,
                       can_create, can_read, can_update, can_delete, can_download, seeded,
                       created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), s.company_id, s.role_id, s.menu_item_id,
       s.c, s.r, s.u, FALSE, s.dl, s.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM tmp_fin_role_menu s
-- An existing row is always rewritten, even to all-unticked: a box that never worked must not
-- start working at the switch.
WHERE s.had_row OR s.c OR s.r OR s.u OR s.dl
ON DUPLICATE KEY UPDATE
    can_create = VALUES(can_create), can_read = VALUES(can_read), can_update = VALUES(can_update),
    can_download = VALUES(can_download),
    deleted = FALSE, deleted_at = NULL, deleted_by = NULL,
    updated_at = VALUES(updated_at), version = role_menu.version + 1;


-- --- users ---------------------------------------------------------------------------
-- Admins are skipped: they always hold every tick. A box is stored only where the user really
-- differs from their roles: a granted / revoked WALLET_RECHARGE, the old branch-manager login
-- tier (top-ups), and a Read the admin set for this one user.

CREATE TABLE tmp_fin_user (
    user_id    BINARY(16) NOT NULL PRIMARY KEY,
    company_id BINARY(16) NOT NULL,
    recharge   BOOLEAN NOT NULL,
    manager    BOOLEAN NOT NULL
);

INSERT INTO tmp_fin_user
SELECT u.id, u.company_id,
       COALESCE(
           (SELECT o.granted FROM user_permission_overrides o WHERE o.user_id = u.id AND o.deleted = FALSE
               AND o.permission_code = 'WALLET_RECHARGE' LIMIT 1),
           EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_fin_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.p_recharge)),
       EXISTS (SELECT 1 FROM user_roles l WHERE l.user_id = u.id AND l.role = 'BRANCH_MANAGER')
       OR EXISTS (SELECT 1 FROM user_company_roles x WHERE x.user_id = u.id AND x.deleted = FALSE
                  AND x.role_code = 'BRANCH_MANAGER')
FROM users u
WHERE u.deleted = FALSE
  AND u.company_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_roles l WHERE l.user_id = u.id
                  AND l.role IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'))
  AND NOT EXISTS (SELECT 1 FROM user_company_roles x WHERE x.user_id = u.id AND x.deleted = FALSE
                  AND x.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'));

CREATE TABLE tmp_fin_user_menu (
    user_id      BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    menu_item_id BINARY(16)   NOT NULL,
    menu_code    VARCHAR(100) NOT NULL,
    grant_id     BINARY(16)   NULL,
    rv_r BOOLEAN NOT NULL, rv_c BOOLEAN NOT NULL,
    old_r BOOLEAN NULL, old_c BOOLEAN NULL, old_u BOOLEAN NULL,
    new_r BOOLEAN NULL, new_c BOOLEAN NULL,
    PRIMARY KEY (user_id, menu_item_id)
);

INSERT INTO tmp_fin_user_menu
    (user_id, company_id, menu_item_id, menu_code, grant_id, rv_r, rv_c, old_r, old_c, old_u)
SELECT tu.user_id, tu.company_id, m.id, m.code, g.id,
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_read),
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_create),
       g.can_read, g.can_create, g.can_update
FROM tmp_fin_user tu
JOIN menu_items m ON m.deleted = FALSE
     AND m.code IN ('branch-wallet', 'wallet-transactions', 'topup-requests', 'wallet-recharge-report', 'finance-reports')
LEFT JOIN user_menu_grants g ON g.user_id = tu.user_id AND g.menu_item_id = m.id AND g.deleted = FALSE;

UPDATE tmp_fin_user_menu s
JOIN tmp_fin_user tu ON tu.user_id = s.user_id
SET -- Unticking Read hides a menu today, and ticking it for one user shows it: both are kept.
    s.new_r = CASE WHEN s.old_r = FALSE AND s.rv_r = TRUE THEN FALSE
                   WHEN s.old_r = TRUE AND s.rv_r = FALSE THEN TRUE
                   -- The top-up list was open to any branch-manager login, whatever the company
                   -- role said; such a user keeps it.
                   WHEN s.menu_code = 'topup-requests' AND tu.manager AND NOT s.rv_r AND s.old_r IS NULL THEN TRUE
                   ELSE NULL END,
    s.new_c = CASE
                  WHEN s.menu_code = 'branch-wallet' AND tu.recharge <> s.rv_c THEN tu.recharge
                  WHEN s.menu_code = 'topup-requests' AND tu.manager AND NOT s.rv_c THEN TRUE
                  ELSE NULL END;

-- User boxes that said something the system did not do. Real Create is what the user can now do
-- (their own value, else their roles'); real Update is the recharge report's re-check only.
INSERT INTO tick_switch_report (company_id, role_id, user_id, menu_code, action, module, stored_value, real_value, created_at)
SELECT company_id, NULL, user_id, menu_code, 'CREATE', 'FINANCE', old_c, COALESCE(new_c, rv_c), UTC_TIMESTAMP(6)
FROM tmp_fin_user_menu WHERE old_c IS NOT NULL AND old_c <> COALESCE(new_c, rv_c)
UNION ALL
SELECT company_id, NULL, user_id, menu_code, 'UPDATE', 'FINANCE', old_u, FALSE, UTC_TIMESTAMP(6)
FROM tmp_fin_user_menu WHERE old_u = TRUE AND menu_code <> 'wallet-recharge-report';

UPDATE user_menu_grants g
JOIN tmp_fin_user_menu s ON s.grant_id = g.id
SET g.can_read = s.new_r, g.can_create = s.new_c,
    g.can_update = CASE WHEN s.menu_code = 'wallet-recharge-report' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
    g.can_delete = NULL,
    g.can_download = CASE WHEN s.menu_code <> 'topup-requests' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
    g.updated_at = UTC_TIMESTAMP(6), g.version = g.version + 1;

INSERT INTO user_menu_grants (id, company_id, user_id, menu_item_id,
                              can_create, can_read, can_update, can_delete, can_download,
                              created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), s.company_id, s.user_id, s.menu_item_id,
       s.new_c, s.new_r,
       CASE WHEN s.menu_code = 'wallet-recharge-report' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
       NULL,
       CASE WHEN s.menu_code <> 'topup-requests' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM tmp_fin_user_menu s
WHERE s.grant_id IS NULL AND (s.new_c IS NOT NULL OR s.new_r IS NOT NULL)
ON DUPLICATE KEY UPDATE
    can_create = VALUES(can_create), can_read = VALUES(can_read), can_update = VALUES(can_update),
    can_delete = VALUES(can_delete), can_download = VALUES(can_download),
    deleted = FALSE, deleted_at = NULL, deleted_by = NULL,
    updated_at = VALUES(updated_at), version = user_menu_grants.version + 1;

DROP TABLE tmp_fin_user_menu;
DROP TABLE tmp_fin_user;
DROP TABLE tmp_fin_role_menu;
DROP TABLE tmp_fin_role;
