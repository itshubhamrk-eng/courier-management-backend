-- =============================================================================
-- V200 — District to District Freight and CP rate level
--
-- A rate table keyed by From District + EITHER a destination District OR a
-- destination State (same six slabs + ODA as district_level_freight), and the two
-- branch columns that let a CP fall back to it. Every existing branch is SELF, so
-- nothing changes on deploy.
-- =============================================================================

CREATE TABLE district_to_district_freight (
    id          BINARY(16) NOT NULL,
    company_id  BINARY(16) NOT NULL,

    from_district_id BINARY(16) NOT NULL,
    to_district_id   BINARY(16) NULL,
    to_state_id      BINARY(16) NULL,

    -- Per-KG rate for the COMPLETE weight once it falls in this slab.
    rate_1_to_15      DECIMAL(19,4) NOT NULL,
    rate_16_to_50     DECIMAL(19,4) NOT NULL,
    rate_51_to_100    DECIMAL(19,4) NOT NULL,
    rate_101_to_1000  DECIMAL(19,4) NOT NULL,
    rate_1001_to_1500 DECIMAL(19,4) NOT NULL,
    rate_1501_to_2000 DECIMAL(19,4) NOT NULL,

    oda_applicable BOOLEAN NOT NULL DEFAULT TRUE,
    oda_charge     DECIMAL(19,4) NOT NULL DEFAULT 250.0000,

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    created_at TIMESTAMP(6) NOT NULL, created_by BINARY(16) NULL,
    updated_at TIMESTAMP(6) NOT NULL, updated_by BINARY(16) NULL,
    deleted    BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMP(6) NULL, deleted_by BINARY(16) NULL,
    version    BIGINT NOT NULL DEFAULT 0,

    PRIMARY KEY (id),
    UNIQUE KEY uk_d2d_district (company_id, from_district_id, to_district_id),
    UNIQUE KEY uk_d2d_state (company_id, from_district_id, to_state_id),
    KEY idx_d2d_from (company_id, from_district_id),
    KEY idx_d2d_to_district (company_id, to_district_id),
    KEY idx_d2d_to_state (company_id, to_state_id),
    KEY idx_d2d_status (company_id, status),

    CONSTRAINT fk_d2d_from_district FOREIGN KEY (from_district_id) REFERENCES master_districts (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_d2d_to_district FOREIGN KEY (to_district_id) REFERENCES master_districts (id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_d2d_to_state FOREIGN KEY (to_state_id) REFERENCES master_states (id)
        ON DELETE RESTRICT,
    CONSTRAINT ck_d2d_one_level CHECK ((to_district_id IS NULL) <> (to_state_id IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = 'District to District freight rates — From District + District or State + six slabs + ODA';

ALTER TABLE branches
    ADD COLUMN rate_level VARCHAR(20) NOT NULL DEFAULT 'SELF',
    ADD COLUMN home_district_id BINARY(16) NULL;

-- The menu row (so it can be ticked per role / user), right after District Level Freight and under
-- the same parent. Every role that already holds District Level Freight gets it the same way.
INSERT INTO menu_items (id, parent_id, code, title, icon, route, permission_module, is_leaf,
                        display_order, is_active, is_system, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), c.parent_id, 'district-to-district-freight',
       'District to District Freight', 'alt_route', '/district-to-district-freight', 'RATE_MASTER', TRUE,
       c.display_order + 1, TRUE, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM menu_items c
WHERE c.code = 'district-level-freight' AND c.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM (SELECT code FROM menu_items) x WHERE x.code = 'district-to-district-freight');

INSERT INTO role_menu (id, company_id, role_id, menu_item_id, can_create, can_read, can_update, can_delete,
                       can_download, seeded, created_at, updated_at, deleted, version)
SELECT UNHEX(REPLACE(UUID(), '-', '')), rm.company_id, rm.role_id, n.id, rm.can_create, rm.can_read,
       rm.can_update, rm.can_delete, rm.can_download, rm.seeded, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), FALSE, 0
FROM role_menu rm
JOIN menu_items c ON c.id = rm.menu_item_id AND c.code = 'district-level-freight'
JOIN menu_items n ON n.code = 'district-to-district-freight'
WHERE rm.deleted = FALSE
  AND NOT EXISTS (SELECT 1 FROM role_menu x WHERE x.role_id = rm.role_id AND x.menu_item_id = n.id);
