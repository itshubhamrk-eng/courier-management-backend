-- =============================================================================
-- V177 — Permission ticks, step 1: storage.
--
--   * role_menu / user_menu_grants gain a Download tick.
--   * user_menu_grants becomes tri-state: NULL in a box means "follow the role",
--     TRUE / FALSE is the admin's explicit choice for that one user. Existing rows keep
--     their values; they are folded to NULL module by module as each module switches.
--   * menu_items gains an explicit is_leaf (grantable) flag, so a menu no longer needs a
--     permission_module to carry tick boxes.
--
-- Forward-only. V176 is the previous migration.
-- =============================================================================

ALTER TABLE role_menu
    ADD COLUMN can_download BOOLEAN NOT NULL DEFAULT FALSE AFTER can_delete,
    -- TRUE on a row written by a tick seed for a role that had no menus assigned. Such a row
    -- gives the tick but does not make the role "follow its assigned menus" in the sidebar.
    ADD COLUMN seeded BOOLEAN NOT NULL DEFAULT FALSE AFTER can_download;

ALTER TABLE user_menu_grants
    MODIFY COLUMN can_create BOOLEAN NULL,
    MODIFY COLUMN can_read   BOOLEAN NULL,
    MODIFY COLUMN can_update BOOLEAN NULL,
    MODIFY COLUMN can_delete BOOLEAN NULL,
    ADD COLUMN can_download BOOLEAN NULL AFTER can_delete;

ALTER TABLE menu_items
    ADD COLUMN is_leaf BOOLEAN NOT NULL DEFAULT FALSE AFTER permission_module;

UPDATE menu_items SET is_leaf = TRUE WHERE permission_module IS NOT NULL;
