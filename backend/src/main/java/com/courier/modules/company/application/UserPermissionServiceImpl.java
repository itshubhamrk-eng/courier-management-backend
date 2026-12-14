package com.courier.modules.company.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.UserMenuGrant;
import com.courier.modules.company.domain.RoleMenu;
import com.courier.modules.company.domain.RoleMenuRepository;
import com.courier.modules.company.domain.UserMenuGrantRepository;
import com.courier.modules.company.domain.Permission;
import com.courier.modules.company.domain.PermissionAction;
import com.courier.modules.company.domain.PermissionModule;
import com.courier.modules.company.domain.PermissionRepository;
import com.courier.modules.company.domain.RolePermission;
import com.courier.modules.company.domain.RolePermissionRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.UserPermissionOverride;
import com.courier.modules.company.domain.UserPermissionOverrideRepository;
import com.courier.modules.company.domain.UserRole;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.security.TickAction;
import com.courier.shared.domain.TimeOrderedUuid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * See {@link UserPermissionService}. Company/branch scoping mirrors
 * {@code UserServiceImpl}'s own {@code assignRole}/{@code removeRole} exactly — a
 * {@code BRANCH_MANAGER} may only touch their own branch's users, the same "assign
 * menus" responsibility that method's own javadoc already describes.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserPermissionServiceImpl implements UserPermissionService {

    private static final String ENTITY = "User";

    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "')";
    private static final String READERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.SUPER_ADMIN + "')";

    private static final Set<PermissionAction> CRUD_ACTIONS =
            java.util.EnumSet.of(PermissionAction.CREATE, PermissionAction.READ,
                    PermissionAction.UPDATE, PermissionAction.DELETE);

    private final CompanyUserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    /**
     * The raw repository, not {@link RolePermissionService}: that service's own
     * {@code resolveEffectiveCodes} is {@code @PreAuthorize}-gated to admins, and
     * {@link #resolveEffectivePermissionCodes} below must also work for a non-admin user
     * resolving their own rights during login, before any admin-shaped SecurityContext
     * exists to satisfy that check.
     */
    private final RolePermissionRepository rolePermissionRepository;
    private final PermissionRepository permissionRepository;
    private final UserPermissionOverrideRepository overrideRepository;
    private final MenuItemRepository menuItemRepository;
    private final UserMenuGrantRepository menuGrantRepository;
    private final RoleMenuRepository roleMenuRepository;
    private final AuditService auditService;
    private final SwitchedMenus switchedMenus;
    private final com.courier.shared.security.TickLookupPort tickLookup;

    @Override
    @Transactional(readOnly = true)
    public List<String> resolveEffectivePermissionCodes(UUID userId) {
        Set<String> codes = new LinkedHashSet<>(roleCodesFor(userId));
        for (UserPermissionOverride override : overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(userId)) {
            if (override.isGranted()) {
                codes.add(override.getPermissionCode());
            } else {
                codes.remove(override.getPermissionCode());
            }
        }
        return codes.stream().sorted().toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public MenuPermissionNode getMenuPermissions(UUID userId) {
        UUID companyId = requireCompany();
        User target = loadWithinCompany(userId, companyId);
        requireManageableByCaller(SecurityUtils.requireCurrentUser(), target);

        Set<String> roleCodes = roleCodesFor(userId);
        Map<String, Boolean> overrideByCode = overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(userId)
                .stream()
                .collect(Collectors.toMap(UserPermissionOverride::getPermissionCode,
                        UserPermissionOverride::isGranted));

        List<MenuItem> all = menuItemRepository.findAllByOrderByDisplayOrderAsc();
        Map<UUID, List<MenuItem>> byParent = all.stream()
                .filter(m -> m.isActive())
                .collect(Collectors.groupingBy(m -> m.getParentId() == null ? ROOT : m.getParentId()));

        Map<UUID, UserMenuGrant> grantByMenu = menuGrantRepository.findAllByUserId(userId).stream()
                .collect(Collectors.toMap(UserMenuGrant::getMenuItemId, g -> g, (a, b) -> a));

        List<MenuPermissionNode> roots = buildNodes(null, byParent, roleCodes, overrideByCode, grantByMenu,
                roleTicksByMenu(userId));
        return new MenuPermissionNode(null, "root", "Menu", null, null, null, 0,
                Map.of(), Map.of(), Map.of(), false, Map.of(), Map.of(), holdsAdminRole(userId), roots);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS)
    public UserPermissionUpdateResult updateUserPermissions(UUID userId, List<MenuPermissionUpdateItem> items) {
        UUID companyId = requireCompany();
        User target = loadWithinCompany(userId, companyId);
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        requireManageableByCaller(caller, target);

        if (items == null || items.isEmpty()) {
            throw new BusinessRuleException("No menu permissions were supplied.");
        }

        Set<String> roleCodes = roleCodesFor(userId);
        Map<String, UserPermissionOverride> existingByCode =
                overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(userId).stream()
                        .collect(Collectors.toMap(UserPermissionOverride::getPermissionCode, o -> o));

        List<UUID> menuItemIds = items.stream().map(MenuPermissionUpdateItem::menuItemId).toList();
        Map<UUID, MenuItem> menuById = menuItemRepository.findAllById(menuItemIds).stream()
                .collect(Collectors.toMap(MenuItem::getId, m -> m));

        List<String> granted = new ArrayList<>();
        List<String> revoked = new ArrayList<>();
        UUID actorId = SecurityUtils.getCurrentUserId().orElse(null);

        // Several menu leaves can name the same module (Shipment Booking/List/Tracking
        // all govern SHIPMENT_*) — they are the same underlying right on different
        // screens, so the client sends the same desired value on each; collapsing to one
        // entry per permission BEFORE writing anything is what keeps that from reading a
        // stale pre-loop snapshot twice and attempting two inserts for the same
        // (company, user, permission) tuple in one request.
        // Each submitted leaf's ticks are stored against that menu item alone.
        Map<UUID, UserMenuGrant> grantByMenu = menuGrantRepository.findAllByUserId(userId).stream()
                .collect(Collectors.toMap(UserMenuGrant::getMenuItemId, g -> g, (a, b) -> a));
        Map<UUID, MenuPermissionUpdateItem> requested = new LinkedHashMap<>();
        Map<UUID, Set<TickAction>> roleTicks = roleTicksByMenu(userId);
        // Checked for the whole request before anything is written: a refused save stores nothing.
        requireAllowedToGrant(caller, userId, items, menuById, grantByMenu, roleTicks);
        for (MenuPermissionUpdateItem item : items) {
            MenuItem menuItem = menuById.get(item.menuItemId());
            if (menuItem == null || menuItem.isGroup()) {
                // A group node (or an unknown id) carries no permission of its own —
                // silently ignored rather than a hard failure, so the client can submit
                // the whole tree (including group rows) in one shot without filtering it.
                continue;
            }
            requested.put(item.menuItemId(), item);
            UserMenuGrant grant = grantByMenu.get(item.menuItemId());
            if (grant == null) {
                grant = UserMenuGrant.builder().userId(userId).menuItemId(item.menuItemId()).build();
                grantByMenu.put(item.menuItemId(), grant);
            }
            if (switchedMenus.contains(menuItem.getCode())) {
                // Decided by ticks: a box equal to what the roles tick is stored as "follow the
                // role", so a later change to the role keeps flowing through to this user.
                Set<TickAction> role = roleTicks.getOrDefault(item.menuItemId(), Set.of());
                grant.setCanCreate(explicitOrNull(item.create(), role.contains(TickAction.CREATE)));
                grant.setCanRead(explicitOrNull(item.read(), role.contains(TickAction.READ)));
                grant.setCanUpdate(explicitOrNull(item.update(), role.contains(TickAction.UPDATE)));
                grant.setCanDelete(explicitOrNull(item.delete(), role.contains(TickAction.DELETE)));
                if (item.download() != null) {
                    grant.setCanDownload(explicitOrNull(item.download(), role.contains(TickAction.DOWNLOAD)));
                }
            } else {
                grant.setCanCreate(item.create());
                grant.setCanRead(item.read());
                grant.setCanUpdate(item.update());
                grant.setCanDelete(item.delete());
                if (item.download() != null) {
                    grant.setCanDownload(item.download());
                }
            }
            menuGrantRepository.save(grant);
        }
        // The user must see their new ticks at once, not after the cache ages out.
        tickLookup.evictUser(userId);

        // A module's right is the union over all of its menus, so unticking one menu only
        // revokes the module when no other menu on it is still ticked. A menu not in this
        // request counts as its stored tick, else as the user's current module-level value.
        Set<PermissionModule> touchedModules = requested.keySet().stream()
                .map(id -> menuById.get(id).getPermissionModule())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<MenuItem> allLeaves = menuItemRepository.findAllByOrderByDisplayOrderAsc().stream()
                .filter(m -> m.isActive() && !m.isGroup() && touchedModules.contains(m.getPermissionModule()))
                .toList();

        Map<Permission, Boolean> wantedByPermission = new LinkedHashMap<>();
        for (PermissionModule module : touchedModules) {
            for (Permission permission : availablePermissions(module)) {
                String code = permission.getPermissionCode();
                UserPermissionOverride current = existingByCode.get(code);
                boolean currentModuleValue = current != null ? current.isGranted() : roleCodes.contains(code);
                boolean union = false;
                for (MenuItem leaf : allLeaves) {
                    if (leaf.getPermissionModule() != module) {
                        continue;
                    }
                    MenuPermissionUpdateItem req = requested.get(leaf.getId());
                    UserMenuGrant stored = grantByMenu.get(leaf.getId());
                    boolean value;
                    if (req != null) {
                        value = switch (permission.getAction()) {
                            case CREATE -> req.create();
                            case READ -> req.read();
                            case UPDATE -> req.update();
                            case DELETE -> req.delete();
                            default -> false;
                        };
                    } else if (stored != null && storedChoice(stored, permission.getAction()) != null) {
                        value = storedChoice(stored, permission.getAction());
                    } else {
                        value = currentModuleValue;
                    }
                    union |= value;
                }
                wantedByPermission.put(permission, union);
            }
        }

        for (Map.Entry<Permission, Boolean> entry : wantedByPermission.entrySet()) {
            Permission permission = entry.getKey();
            String code = permission.getPermissionCode();
            boolean want = entry.getValue();
            boolean roleHas = roleCodes.contains(code);
            UserPermissionOverride existing = existingByCode.get(code);
            // What the user's effective right actually was before this call — an
            // override (if any) wins over the role default, same rule
            // resolveEffectivePermissionCodes applies.
            boolean before = existing != null ? existing.isGranted() : roleHas;

            if (want == roleHas) {
                // Matches the role default again: no override should remain.
                if (existing != null) {
                    existing.softDelete(actorId);
                    overrideRepository.save(existing);
                }
            } else if (existing != null) {
                existing.setGranted(want);
                overrideRepository.save(existing);
            } else {
                // A prior "reverted to default" may have left a soft-deleted row for this
                // exact (user, permission) — the unique key does not know about `deleted`,
                // so that row must be resurrected rather than inserted alongside.
                UserPermissionOverride resurrected = overrideRepository
                        .findAnyByUserAndPermissionIncludingDeleted(TimeOrderedUuid.toBytes(companyId),
                                TimeOrderedUuid.toBytes(userId), TimeOrderedUuid.toBytes(permission.getId()))
                        .orElse(null);
                if (resurrected != null) {
                    resurrected.restore();
                    resurrected.setGranted(want);
                    overrideRepository.save(resurrected);
                } else {
                    overrideRepository.save(UserPermissionOverride.of(userId, permission, want));
                }
            }

            if (before != want) {
                (want ? granted : revoked).add(code);
            }
        }

        if (!granted.isEmpty() || !revoked.isEmpty()) {
            log.info("User {} menu permissions changed by {}: +{} -{}",
                    target.getEmail(), currentActor(), granted.size(), revoked.size());
            auditService.record(AuditAction.USER_PERMISSIONS_UPDATED, ENTITY, userId,
                    Map.of("email", target.getEmail(), "granted", granted, "revoked", revoked));
        }

        return new UserPermissionUpdateResult(granted, revoked, resolveEffectivePermissionCodes(userId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> deniedMenuCodes(UUID userId) {
        List<UserMenuGrant> grants = menuGrantRepository.findAllByUserId(userId);
        if (grants.isEmpty()) {
            return List.of();
        }
        Map<UUID, MenuItem> menuById = menuItemRepository.findAllById(
                        grants.stream().map(UserMenuGrant::getMenuItemId).toList()).stream()
                .collect(Collectors.toMap(MenuItem::getId, m -> m));
        List<String> denied = new ArrayList<>();
        for (UserMenuGrant grant : grants) {
            MenuItem menu = menuById.get(grant.getMenuItemId());
            // Only an explicit untick denies; an unset box follows the role.
            if (menu == null || menu.isGroup() || !Boolean.FALSE.equals(grant.getCanRead())) {
                continue;
            }
            // A module with no READ checkbox can never be "unticked" for reading.
            boolean hasRead = availablePermissions(menu.getPermissionModule()).stream()
                    .anyMatch(p -> p.getAction() == PermissionAction.READ);
            if (hasRead) {
                denied.add(menu.getCode());
            }
        }
        return denied;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> allowedMenuCodes(UUID userId) {
        List<UUID> roleIds = userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .map(UserRole::getRoleId)
                .toList();
        Set<UUID> menuIds = new LinkedHashSet<>();
        if (!roleIds.isEmpty()) {
            roleMenuRepository.findAllByRoleIdIn(roleIds).stream()
                    .filter(RoleMenu::isCanRead)
                    .map(RoleMenu::getMenuItemId)
                    .forEach(menuIds::add);
        }
        // A menu ticked for this one user (User Permissions screen) shows as well, even when
        // none of the user's roles holds it.
        menuGrantRepository.findAllByUserId(userId).stream()
                .filter(g -> Boolean.TRUE.equals(g.getCanRead()))
                .map(UserMenuGrant::getMenuItemId)
                .forEach(menuIds::add);
        if (menuIds.isEmpty()) {
            return List.of();
        }
        Set<String> denied = new HashSet<>(deniedMenuCodes(userId));
        return menuItemRepository.findAllById(menuIds).stream()
                .filter(MenuItem::isActive)
                .filter(m -> !m.isGroup())
                .map(MenuItem::getCode)
                // A menu decided by ticks is shown by its Read tick, not by this list.
                .filter(code -> !switchedMenus.contains(code))
                .filter(code -> !denied.contains(code))
                .sorted()
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> menuAssignedRoleCodes(UUID userId) {
        List<UserRole> roles = userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId);
        if (roles.isEmpty()) {
            return List.of();
        }
        List<RoleMenu> readable = roleMenuRepository.findAllByRoleIdIn(
                        roles.stream().map(UserRole::getRoleId).toList()).stream()
                .filter(RoleMenu::isCanRead)
                .toList();
        // Rows on menus decided by ticks do not count: every role has those once its module is
        // switched, and counting them would move a built-in role off the built-in sidebar rules
        // for all the menus not switched yet.
        Set<UUID> switchedIds = readable.isEmpty() ? Set.of()
                : menuItemRepository.findAllById(
                                readable.stream().map(RoleMenu::getMenuItemId).distinct().toList()).stream()
                        .filter(m -> switchedMenus.contains(m.getCode()))
                        .map(MenuItem::getId)
                        .collect(Collectors.toSet());
        Set<UUID> withMenus = readable.stream()
                .filter(row -> !switchedIds.contains(row.getMenuItemId()))
                .map(RoleMenu::getRoleId)
                .collect(Collectors.toSet());
        return roles.stream()
                .filter(r -> withMenus.contains(r.getRoleId()))
                .map(UserRole::getRoleCode)
                .distinct()
                .toList();
    }

    // -------------------------------------------------------------------- helpers

    /** Sentinel key for top-level nodes in the parent-grouped map — {@code null} cannot be a map key. */
    private static final UUID ROOT = new UUID(0L, 0L);

    /** {@code null} when the box follows the role; only the four module-level actions have a box here. */
    private static Boolean storedChoice(UserMenuGrant grant, PermissionAction action) {
        return switch (action) {
            case CREATE -> grant.getCanCreate();
            case READ -> grant.getCanRead();
            case UPDATE -> grant.getCanUpdate();
            case DELETE -> grant.getCanDelete();
            default -> Boolean.FALSE;
        };
    }

    /**
     * Stops a non-admin from raising their own access through this screen: they may not edit
     * their own permissions, and on a menu decided by ticks they may not give a box they do
     * not hold themselves. Unticking, and leaving a tick the user already has, is always fine.
     */
    private void requireAllowedToGrant(AuthenticatedUser caller, UUID userId, List<MenuPermissionUpdateItem> items,
                                       Map<UUID, MenuItem> menuById, Map<UUID, UserMenuGrant> grantByMenu,
                                       Map<UUID, Set<TickAction>> roleTicks) {
        if (caller.isSuperAdmin() || caller.isPlatformAdmin() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return;
        }
        if (Objects.equals(caller.userId(), userId)) {
            throw new BusinessRuleException("You cannot change your own permissions.");
        }
        com.courier.shared.security.EffectiveTicks own =
                tickLookup.ticksOf(caller.userId(), caller.companyId(), caller.roles());
        for (MenuPermissionUpdateItem item : items) {
            MenuItem menu = menuById.get(item.menuItemId());
            if (menu == null || menu.isGroup() || !switchedMenus.contains(menu.getCode())) {
                continue;
            }
            Set<TickAction> role = roleTicks.getOrDefault(item.menuItemId(), Set.of());
            UserMenuGrant stored = grantByMenu.get(item.menuItemId());
            for (TickAction action : TickAction.values()) {
                Boolean asked = switch (action) {
                    case CREATE -> item.create();
                    case READ -> item.read();
                    case UPDATE -> item.update();
                    case DELETE -> item.delete();
                    case DOWNLOAD -> item.download();
                };
                if (!Boolean.TRUE.equals(asked)) {
                    continue;
                }
                Boolean choice = stored == null ? null : stored.choice(action);
                boolean alreadyHas = choice != null ? choice : role.contains(action);
                if (!alreadyHas && !own.can(menu.getCode(), action)) {
                    String box = action.name().charAt(0) + action.name().substring(1).toLowerCase();
                    throw new BusinessRuleException("You cannot give %s on %s because you do not have it yourself."
                            .formatted(box, menu.getTitle()));
                }
            }
        }
    }

    /** An admin always has every tick, whatever is stored for them. */
    private boolean holdsAdminRole(UUID userId) {
        return userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .map(UserRole::getRoleCode)
                .anyMatch(code -> Roles.COMPANY_ADMIN.equals(code) || Roles.SUPER_ADMIN.equals(code)
                        || Roles.PLATFORM_ADMIN.equals(code));
    }

    private static Boolean explicitOrNull(boolean asked, boolean roleTicks) {
        return asked == roleTicks ? null : asked;
    }

    /** What the user's roles tick, per menu: ticked when any role ticks it. */
    private Map<UUID, Set<TickAction>> roleTicksByMenu(UUID userId) {
        List<UUID> roleIds = userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .map(UserRole::getRoleId).toList();
        Map<UUID, Set<TickAction>> byMenu = new java.util.HashMap<>();
        if (roleIds.isEmpty()) {
            return byMenu;
        }
        for (RoleMenu row : roleMenuRepository.findAllByRoleIdIn(roleIds)) {
            Set<TickAction> ticked = byMenu.computeIfAbsent(row.getMenuItemId(),
                    id -> java.util.EnumSet.noneOf(TickAction.class));
            for (TickAction action : TickAction.values()) {
                if (row.allows(action)) {
                    ticked.add(action);
                }
            }
        }
        return byMenu;
    }

    private List<MenuPermissionNode> buildNodes(UUID parentId, Map<UUID, List<MenuItem>> byParent,
                                                Set<String> roleCodes, Map<String, Boolean> overrideByCode,
                                                Map<UUID, UserMenuGrant> grantByMenu,
                                                Map<UUID, Set<TickAction>> roleTicks) {
        List<MenuItem> children = byParent.getOrDefault(parentId == null ? ROOT : parentId, List.of());
        List<MenuPermissionNode> nodes = new ArrayList<>();
        for (MenuItem item : children.stream()
                .sorted(Comparator.comparingInt(MenuItem::getDisplayOrder)).toList()) {
            List<MenuPermissionNode> kids = buildNodes(item.getId(), byParent, roleCodes, overrideByCode,
                    grantByMenu, roleTicks);

            boolean switched = !item.isGroup() && switchedMenus.contains(item.getCode());
            Map<TickAction, Boolean> tickRoleDefault = new EnumMap<>(TickAction.class);
            Map<TickAction, Boolean> tickEffective = new EnumMap<>(TickAction.class);
            if (!item.isGroup()) {
                Set<TickAction> role = roleTicks.getOrDefault(item.getId(), Set.of());
                UserMenuGrant own = grantByMenu.get(item.getId());
                for (TickAction action : TickAction.values()) {
                    Boolean choice = own == null ? null : own.choice(action);
                    tickRoleDefault.put(action, role.contains(action));
                    tickEffective.put(action, choice != null ? choice : role.contains(action));
                }
            }

            Map<PermissionAction, Boolean> roleDefault = new EnumMap<>(PermissionAction.class);
            Map<PermissionAction, Boolean> effective = new EnumMap<>(PermissionAction.class);
            Map<PermissionAction, Boolean> overridden = new EnumMap<>(PermissionAction.class);

            if (!item.isGroup()) {
                UserMenuGrant grant = grantByMenu.get(item.getId());
                for (Permission permission : availablePermissions(item.getPermissionModule())) {
                    boolean roleHas = roleCodes.contains(permission.getPermissionCode());
                    Boolean override = overrideByCode.get(permission.getPermissionCode());
                    roleDefault.put(permission.getAction(), roleHas);
                    if (switched) {
                        // Decided by ticks: the same four boxes, read from the tick tables.
                        TickAction tick = TickAction.valueOf(permission.getAction().name());
                        roleDefault.put(permission.getAction(), tickRoleDefault.get(tick));
                        overridden.put(permission.getAction(),
                                !tickEffective.get(tick).equals(tickRoleDefault.get(tick)));
                        effective.put(permission.getAction(), tickEffective.get(tick));
                    } else if (grant != null && storedChoice(grant, permission.getAction()) != null) {
                        // This menu's own tick, independent of every other menu on the module.
                        boolean ticked = grant.allows(permission.getAction());
                        overridden.put(permission.getAction(), ticked != roleHas);
                        effective.put(permission.getAction(), ticked);
                    } else {
                        overridden.put(permission.getAction(), override != null);
                        effective.put(permission.getAction(), override != null ? override : roleHas);
                    }
                }
            }

            nodes.add(new MenuPermissionNode(item.getId(), item.getCode(), item.getTitle(), item.getIcon(),
                    item.getRoute(), item.getPermissionModule(), item.getDisplayOrder(),
                    roleDefault, effective, overridden, switched, tickRoleDefault, tickEffective, false, kids));
        }
        return nodes;
    }

    /** This module's catalogue rows restricted to the four CRUD actions a menu checkbox offers. */
    private List<Permission> availablePermissions(PermissionModule module) {
        if (module == null) {
            return List.of();
        }
        return permissionRepository.findAllByModuleOrderByDisplayOrderAsc(module).stream()
                .filter(p -> CRUD_ACTIONS.contains(p.getAction()))
                .toList();
    }

    private Set<String> roleCodesFor(UUID userId) {
        List<UUID> roleIds = userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .map(UserRole::getRoleId)
                .toList();
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        return rolePermissionRepository.findAllByRoleIdIn(roleIds).stream()
                .map(RolePermission::getPermissionCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private User loadWithinCompany(UUID id, UUID companyId) {
        return userRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. User permissions are scoped to a "
                        + "company, so this must be done by a user of that company."));
    }

    /** Same rule {@code UserServiceImpl.requireManageableByCaller} enforces: a company
     *  admin (or super admin) may touch any user; a branch manager only their own branch's. */
    private void requireManageableByCaller(AuthenticatedUser caller, User target) {
        if (caller.isSuperAdmin() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return;
        }
        if (caller.hasRole(Roles.BRANCH_MANAGER)) {
            User self = userRepository.findByIdWithinCompany(caller.userId(), caller.companyId()).orElse(null);
            if (self != null && self.getBranchId() != null
                    && Objects.equals(self.getBranchId(), target.getBranchId())) {
                return;
            }
        }
        throw new ForbiddenException("You may only manage permissions for users of your own branch.");
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUser()
                .map(user -> user.email() == null ? user.userId().toString() : user.email())
                .orElse("system");
    }
}
