-- Shipments move to permission ticks. This migration sets the ticks so that, the moment the
-- switch happens, every role and user can do exactly what they can do today on these menus:
--   booking, quick-booking, business-booking, consignment-booking  (Create = book a shipment)
--   shipment-search                                                (Update = edit, Delete = cancel,
--                                                                   Download = export the list)
--   track
--
-- "Today" means what the server and the sidebar really allow, not what a box says:
--   book    : the user holds SHIPMENT_CREATE
--   edit    : the user holds SHIPMENT_UPDATE, or is a company admin / branch manager / operator
--   cancel  : the user holds SHIPMENT_DELETE, or is a company admin / branch manager / operator
--   see menu: the role's assigned menus when it has any; otherwise the built-in rule
--             (booking screens with SHIPMENT_CREATE, Shipment Search with SHIPMENT_READ);
--             Track is shown to everyone
--
-- A box that says something different from what really happens today is recorded in
-- tick_switch_report and then set to what really happens. No tick is removed from a role.

-- Safe to run again after a failure part-way: MySQL commits on every CREATE / DROP.
DROP TABLE IF EXISTS tmp_tick_user_menu;
DROP TABLE IF EXISTS tmp_tick_user;
DROP TABLE IF EXISTS tmp_tick_role_menu;
DROP TABLE IF EXISTS tmp_tick_role;

CREATE TABLE IF NOT EXISTS tick_switch_report (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    company_id   BINARY(16)   NOT NULL,
    role_id      BINARY(16)   NULL COMMENT 'Set when the box belongs to a role',
    user_id      BINARY(16)   NULL COMMENT 'Set when the box belongs to one user',
    menu_code    VARCHAR(100) NOT NULL,
    action       VARCHAR(20)  NOT NULL,
    module       VARCHAR(50)  NOT NULL,
    stored_value BOOLEAN      NOT NULL COMMENT 'What the box said before the switch',
    real_value   BOOLEAN      NOT NULL COMMENT 'What the system really allowed, kept after the switch',
    created_at   TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_tick_switch_report_company (company_id, module)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'Permission boxes that had no real effect before a module moved to ticks';

-- Track has always been shown to everyone; make sure it counts as a tickable menu.
UPDATE menu_items SET is_leaf = TRUE
WHERE code IN ('booking', 'quick-booking', 'business-booking', 'consignment-booking', 'shipment-search', 'track');


-- --- roles ---------------------------------------------------------------------------

CREATE TABLE tmp_tick_role (
    role_id    BINARY(16) NOT NULL PRIMARY KEY,
    company_id BINARY(16) NOT NULL,
    tier_w     BOOLEAN NOT NULL,
    built_in   BOOLEAN NOT NULL,
    assigned   BOOLEAN NOT NULL,
    p_create   BOOLEAN NOT NULL,
    p_read     BOOLEAN NOT NULL,
    p_update   BOOLEAN NOT NULL,
    p_delete   BOOLEAN NOT NULL
);

INSERT INTO tmp_tick_role
SELECT r.id, r.company_id,
       r.role_code IN ('COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR'),
       r.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN', 'BRANCH_MANAGER', 'HUB_MANAGER',
                       'BOOKING_OPERATOR', 'DELIVERY_OPERATOR', 'ACCOUNTS', 'FINANCE_USER',
                       'CUSTOMER_SERVICE', 'VIEWER'),
       EXISTS (SELECT 1 FROM role_menu m WHERE m.role_id = r.id AND m.deleted = FALSE AND m.can_read = TRUE),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'SHIPMENT_CREATE'),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'SHIPMENT_READ'),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'SHIPMENT_UPDATE'),
       EXISTS (SELECT 1 FROM role_permissions p WHERE p.role_id = r.id AND p.deleted = FALSE
               AND p.permission_code = 'SHIPMENT_DELETE')
FROM company_roles r
WHERE r.deleted = FALSE;

-- What each role must hold on each of the six menus.
CREATE TABLE tmp_tick_role_menu (
    role_id      BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    menu_item_id BINARY(16)   NOT NULL,
    menu_code    VARCHAR(100) NOT NULL,
    had_row      BOOLEAN NOT NULL,
    old_create   BOOLEAN NOT NULL,
    old_update   BOOLEAN NOT NULL,
    old_delete   BOOLEAN NOT NULL,
    c  BOOLEAN NOT NULL,
    r  BOOLEAN NOT NULL,
    u  BOOLEAN NOT NULL,
    d  BOOLEAN NOT NULL,
    dl BOOLEAN NOT NULL,
    seeded BOOLEAN NOT NULL,
    PRIMARY KEY (role_id, menu_item_id)
);

INSERT INTO tmp_tick_role_menu
SELECT t.role_id, t.company_id, m.id, m.code,
       e.id IS NOT NULL,
       COALESCE(e.can_create, FALSE), COALESCE(e.can_update, FALSE), COALESCE(e.can_delete, FALSE),
       -- Create
       COALESCE(e.can_create, FALSE) OR (m.code <> 'shipment-search' AND m.code <> 'track' AND t.p_create),
       -- Read (shown in the sidebar)
       CASE
           WHEN m.code = 'track' THEN TRUE
           WHEN t.assigned THEN COALESCE(e.can_read, FALSE)
           WHEN NOT t.built_in THEN FALSE
           WHEN m.code = 'shipment-search' THEN t.p_read
           ELSE t.p_create
       END,
       -- Update / Delete live on Shipment Search
       COALESCE(e.can_update, FALSE) OR (m.code = 'shipment-search' AND (t.p_update OR t.tier_w)),
       COALESCE(e.can_delete, FALSE) OR (m.code = 'shipment-search' AND (t.p_delete OR t.tier_w)),
       FALSE,
       -- Not the admin's own assignment: the role had no menus assigned, or this is the Track
       -- row every role gets. Such rows must not switch the role to "assigned menus only".
       (NOT t.assigned) OR (m.code = 'track' AND COALESCE(e.can_read, FALSE) = FALSE)
FROM tmp_tick_role t
JOIN menu_items m ON m.deleted = FALSE
     AND m.code IN ('booking', 'quick-booking', 'business-booking', 'consignment-booking', 'shipment-search', 'track')
LEFT JOIN role_menu e ON e.role_id = t.role_id AND e.menu_item_id = m.id AND e.deleted = FALSE;

-- Whoever sees the shipment list can export it today.
UPDATE tmp_tick_role_menu SET dl = TRUE WHERE menu_code = 'shipment-search' AND r = TRUE;

-- Role boxes that were unticked but had no effect.
INSERT INTO tick_switch_report (company_id, role_id, user_id, menu_code, action, module, stored_value, real_value, created_at)
SELECT company_id, role_id, NULL, menu_code, 'CREATE', 'SHIPMENT', FALSE, TRUE, UTC_TIMESTAMP(6)
FROM tmp_tick_role_menu WHERE had_row AND c = TRUE AND old_create = FALSE
UNION ALL
SELECT company_id, role_id, NULL, menu_code, 'UPDATE', 'SHIPMENT', FALSE, TRUE, UTC_TIMESTAMP(6)
FROM tmp_tick_role_menu WHERE had_row AND u = TRUE AND old_update = FALSE
UNION ALL
SELECT company_id, role_id, NULL, menu_code, 'DELETE', 'SHIPMENT', FALSE, TRUE, UTC_TIMESTAMP(6)
FROM tmp_tick_role_menu WHERE had_row AND d = TRUE AND old_delete = FALSE;

INSERT INTO role_menu (id, company_id, role_id, menu_item_id,
                       can_create, can_read, can_update, can_delete, can_download, seeded,
                       created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), s.company_id, s.role_id, s.menu_item_id,
       s.c, s.r, s.u, s.d, s.dl, s.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM tmp_tick_role_menu s
WHERE s.c OR s.r OR s.u OR s.d OR s.dl
ON DUPLICATE KEY UPDATE
    can_create = VALUES(can_create), can_read = VALUES(can_read), can_update = VALUES(can_update),
    can_delete = VALUES(can_delete), can_download = VALUES(can_download), seeded = VALUES(seeded),
    deleted = FALSE, deleted_at = NULL, deleted_by = NULL,
    updated_at = VALUES(updated_at), version = role_menu.version + 1;


-- --- users ---------------------------------------------------------------------------
-- Admins are skipped: they always hold every tick.

CREATE TABLE tmp_tick_user (
    user_id    BINARY(16) NOT NULL PRIMARY KEY,
    company_id BINARY(16) NOT NULL,
    t_create   BOOLEAN NOT NULL,
    t_update   BOOLEAN NOT NULL,
    t_delete   BOOLEAN NOT NULL
);

INSERT INTO tmp_tick_user
SELECT u.id, u.company_id,
       COALESCE(
           (SELECT o.granted FROM user_permission_overrides o WHERE o.user_id = u.id AND o.deleted = FALSE
               AND o.permission_code = 'SHIPMENT_CREATE' LIMIT 1),
           EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_tick_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.p_create)),
       (EXISTS (SELECT 1 FROM user_roles l WHERE l.user_id = u.id AND l.role IN ('BRANCH_MANAGER', 'OPERATOR'))
        OR EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_tick_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.tier_w)
        OR COALESCE(
           (SELECT o.granted FROM user_permission_overrides o WHERE o.user_id = u.id AND o.deleted = FALSE
               AND o.permission_code = 'SHIPMENT_UPDATE' LIMIT 1),
           EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_tick_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.p_update))),
       (EXISTS (SELECT 1 FROM user_roles l WHERE l.user_id = u.id AND l.role IN ('BRANCH_MANAGER', 'OPERATOR'))
        OR EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_tick_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.tier_w)
        OR COALESCE(
           (SELECT o.granted FROM user_permission_overrides o WHERE o.user_id = u.id AND o.deleted = FALSE
               AND o.permission_code = 'SHIPMENT_DELETE' LIMIT 1),
           EXISTS (SELECT 1 FROM user_company_roles x JOIN tmp_tick_role t ON t.role_id = x.role_id
                   WHERE x.user_id = u.id AND x.deleted = FALSE AND t.p_delete)))
FROM users u
WHERE u.deleted = FALSE
  AND u.company_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM user_roles l WHERE l.user_id = u.id
                  AND l.role IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'))
  AND NOT EXISTS (SELECT 1 FROM user_company_roles x WHERE x.user_id = u.id AND x.deleted = FALSE
                  AND x.role_code IN ('SUPER_ADMIN', 'PLATFORM_ADMIN', 'COMPANY_ADMIN'));

-- Per user and menu: what the roles now give, what is stored for the user, and what the user needs.
CREATE TABLE tmp_tick_user_menu (
    user_id      BINARY(16)   NOT NULL,
    company_id   BINARY(16)   NOT NULL,
    menu_item_id BINARY(16)   NOT NULL,
    menu_code    VARCHAR(100) NOT NULL,
    grant_id     BINARY(16)   NULL,
    rv_c BOOLEAN NOT NULL, rv_r BOOLEAN NOT NULL, rv_u BOOLEAN NOT NULL, rv_d BOOLEAN NOT NULL,
    old_c BOOLEAN NULL, old_r BOOLEAN NULL, old_u BOOLEAN NULL, old_d BOOLEAN NULL,
    new_c BOOLEAN NULL, new_r BOOLEAN NULL, new_u BOOLEAN NULL, new_d BOOLEAN NULL,
    PRIMARY KEY (user_id, menu_item_id)
);

INSERT INTO tmp_tick_user_menu
    (user_id, company_id, menu_item_id, menu_code, grant_id, rv_c, rv_r, rv_u, rv_d, old_c, old_r, old_u, old_d)
SELECT tu.user_id, tu.company_id, m.id, m.code, g.id,
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_create),
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_read),
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_update),
       EXISTS (SELECT 1 FROM user_company_roles x JOIN role_menu rm ON rm.role_id = x.role_id
               WHERE x.user_id = tu.user_id AND x.deleted = FALSE AND rm.menu_item_id = m.id
                 AND rm.deleted = FALSE AND rm.can_delete),
       g.can_create, g.can_read, g.can_update, g.can_delete
FROM tmp_tick_user tu
JOIN menu_items m ON m.deleted = FALSE
     AND m.code IN ('booking', 'quick-booking', 'business-booking', 'consignment-booking', 'shipment-search', 'track')
LEFT JOIN user_menu_grants g ON g.user_id = tu.user_id AND g.menu_item_id = m.id AND g.deleted = FALSE;

-- A box is stored only when the user differs from their roles; otherwise it follows the role (NULL).
UPDATE tmp_tick_user_menu s
JOIN tmp_tick_user tu ON tu.user_id = s.user_id
SET s.new_c = CASE WHEN s.menu_code IN ('shipment-search', 'track') THEN NULL
                   WHEN tu.t_create = s.rv_c THEN NULL ELSE tu.t_create END,
    s.new_u = CASE WHEN s.menu_code <> 'shipment-search' THEN NULL
                   WHEN tu.t_update = s.rv_u THEN NULL ELSE tu.t_update END,
    s.new_d = CASE WHEN s.menu_code <> 'shipment-search' THEN NULL
                   WHEN tu.t_delete = s.rv_d THEN NULL ELSE tu.t_delete END,
    -- Unticking Read hides a menu today, and ticking it for one user shows it even when no role
    -- holds it: both are kept. A box that only repeats the roles follows the role (NULL).
    s.new_r = CASE WHEN s.old_r = FALSE AND s.rv_r = TRUE THEN FALSE
                   WHEN s.old_r = TRUE AND s.rv_r = FALSE THEN TRUE
                   ELSE NULL END;

-- User boxes that said something the system did not do.
INSERT INTO tick_switch_report (company_id, role_id, user_id, menu_code, action, module, stored_value, real_value, created_at)
SELECT s.company_id, NULL, s.user_id, s.menu_code, 'CREATE', 'SHIPMENT', s.old_c, tu.t_create, UTC_TIMESTAMP(6)
FROM tmp_tick_user_menu s JOIN tmp_tick_user tu ON tu.user_id = s.user_id
WHERE s.menu_code NOT IN ('shipment-search', 'track') AND s.old_c IS NOT NULL AND s.old_c <> tu.t_create
UNION ALL
SELECT s.company_id, NULL, s.user_id, s.menu_code, 'UPDATE', 'SHIPMENT', s.old_u, tu.t_update, UTC_TIMESTAMP(6)
FROM tmp_tick_user_menu s JOIN tmp_tick_user tu ON tu.user_id = s.user_id
WHERE s.menu_code = 'shipment-search' AND s.old_u IS NOT NULL AND s.old_u <> tu.t_update
UNION ALL
SELECT s.company_id, NULL, s.user_id, s.menu_code, 'DELETE', 'SHIPMENT', s.old_d, tu.t_delete, UTC_TIMESTAMP(6)
FROM tmp_tick_user_menu s JOIN tmp_tick_user tu ON tu.user_id = s.user_id
WHERE s.menu_code = 'shipment-search' AND s.old_d IS NOT NULL AND s.old_d <> tu.t_delete;

UPDATE user_menu_grants g
JOIN tmp_tick_user_menu s ON s.grant_id = g.id
SET g.can_create = s.new_c, g.can_read = s.new_r, g.can_update = s.new_u, g.can_delete = s.new_d,
    -- Whoever sees the shipment list can export it today; same for a user shown it personally.
    g.can_download = CASE WHEN s.menu_code = 'shipment-search' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
    g.updated_at = UTC_TIMESTAMP(6), g.version = g.version + 1;

INSERT INTO user_menu_grants (id, company_id, user_id, menu_item_id,
                              can_create, can_read, can_update, can_delete, can_download,
                              created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), s.company_id, s.user_id, s.menu_item_id,
       s.new_c, s.new_r, s.new_u, s.new_d,
       CASE WHEN s.menu_code = 'shipment-search' AND s.new_r = TRUE THEN TRUE ELSE NULL END,
       UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM tmp_tick_user_menu s
WHERE s.grant_id IS NULL
  AND (s.new_c IS NOT NULL OR s.new_r IS NOT NULL OR s.new_u IS NOT NULL OR s.new_d IS NOT NULL)
ON DUPLICATE KEY UPDATE
    can_create = VALUES(can_create), can_read = VALUES(can_read), can_update = VALUES(can_update),
    can_delete = VALUES(can_delete), can_download = VALUES(can_download),
    deleted = FALSE, deleted_at = NULL, deleted_by = NULL,
    updated_at = VALUES(updated_at), version = user_menu_grants.version + 1;

DROP TABLE tmp_tick_user_menu;
DROP TABLE tmp_tick_user;
DROP TABLE tmp_tick_role_menu;
DROP TABLE tmp_tick_role;
