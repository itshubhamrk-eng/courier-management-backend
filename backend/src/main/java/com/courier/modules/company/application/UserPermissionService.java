package com.courier.modules.company.application;

import com.courier.modules.company.domain.PermissionAction;
import com.courier.modules.company.domain.PermissionModule;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A user's effective permissions: their role(s)' defaults, overridable one user at a
 * time without touching the role.
 *
 * <p>There is deliberately no "assign role defaults to a new user" operation — a new
 * user starts with zero rows in {@code user_permission_overrides}, so
 * {@link #resolveEffectivePermissionCodes} already returns exactly their role's grants.
 * The moment an admin saves a change through {@link #updateUserPermissions}, only the
 * codes that actually differ from the role default become override rows; everything
 * else keeps tracking the role, including future changes to it.
 */
public interface UserPermissionService {

    /**
     * Role codes unioned with granted overrides, minus revoked overrides. The single
     * function both JWT issuance ({@code UserPermissionsPort}) and the permission-matrix
     * screen call — there is exactly one way this is computed.
     *
     * <p>Deliberately <b>not</b> {@code @PreAuthorize}-gated: this runs during login/
     * token-refresh, before a normal authenticated {@code SecurityContext} exists for the
     * caller to be checked against, and {@code userId} is always either the token's own
     * subject or a target already authorised by the calling method.
     */
    List<String> resolveEffectivePermissionCodes(UUID userId);

    /**
     * The full menu tree, each grantable leaf annotated with the role default, the
     * effective value and whether the user has overridden it, for each of that leaf
     * module's available CRUD actions.
     */
    MenuPermissionNode getMenuPermissions(UUID userId);

    /**
     * Diffs the requested matrix against the user's role defaults and persists only the
     * deltas — a leaf left at its role default gets no override row (or has a stale one
     * removed).
     */
    UserPermissionUpdateResult updateUserPermissions(UUID userId, List<MenuPermissionUpdateItem> items);

    /**
     * Codes of the menus an admin explicitly unticked READ for, for one user. The sidebar
     * hides exactly these; a menu with no stored tick is never listed.
     */
    List<String> deniedMenuCodes(UUID userId);

    /**
     * Menu codes the user may see: those their active roles hold in {@code role_menu} with READ,
     * minus any an admin unticked for this one user. Empty when the roles hold no menus.
     */
    List<String> allowedMenuCodes(UUID userId);

    /** Codes of the user's roles that have menus assigned on the role menu screen. The sidebar
     *  of a user holding such a role follows those menus instead of the built-in role rules. */
    List<String> menuAssignedRoleCodes(UUID userId);

    /** @param download the Download box; {@code null} when the client did not send it (left as stored) */
    record MenuPermissionUpdateItem(UUID menuItemId, boolean create, boolean read,
                                    boolean update, boolean delete, Boolean download) {

        /** Without the Download box. */
        public MenuPermissionUpdateItem(UUID menuItemId, boolean create, boolean read,
                                        boolean update, boolean delete) {
            this(menuItemId, create, read, update, delete, null);
        }
    }

    /**
     * One node of the annotated tree. {@code module}/action maps are null for a group node.
     *
     * @param switched        this menu is decided by permission ticks
     * @param tickRoleDefault for a leaf: what the user's roles tick, per box
     * @param tickEffective   for a leaf: what the user ends up with, per box
     */
    record MenuPermissionNode(UUID id, String code, String title, String icon, String route,
                              PermissionModule module, int displayOrder,
                              Map<PermissionAction, Boolean> roleDefault,
                              Map<PermissionAction, Boolean> effective,
                              Map<PermissionAction, Boolean> overridden,
                              boolean switched,
                              Map<com.courier.shared.security.TickAction, Boolean> tickRoleDefault,
                              Map<com.courier.shared.security.TickAction, Boolean> tickEffective,
                              boolean admin,
                              List<MenuPermissionNode> children) {
    }

    record UserPermissionUpdateResult(List<String> granted, List<String> revoked,
                                      List<String> effectivePermissions) {
    }
}
