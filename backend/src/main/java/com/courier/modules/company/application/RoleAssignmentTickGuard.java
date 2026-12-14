package com.courier.modules.company.application;

import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.RoleMenu;
import com.courier.modules.company.domain.RoleMenuRepository;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import com.courier.shared.security.TickLookupPort;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The permission-tick grant rules, applied to handing out roles: nobody but an admin may
 * change their own roles, or assign a role that gives a tick they do not hold themselves.
 * Without this, assigning a role would be a way round the same rules on the User Permissions
 * screen. Only menus decided by ticks are checked.
 */
@Component
@RequiredArgsConstructor
public class RoleAssignmentTickGuard {

    private final TickLookupPort tickLookup;
    private final RoleMenuRepository roleMenuRepository;
    private final MenuItemRepository menuItemRepository;
    private final SwitchedMenus switchedMenus;

    /** @throws BusinessRuleException naming the first box the caller may not hand out */
    public void requireMayAssign(AuthenticatedUser caller, UUID targetUserId, UUID roleId, String roleName) {
        if (isAdmin(caller)) {
            return;
        }
        requireNotSelf(caller, targetUserId);
        List<RoleMenu> rows = roleMenuRepository.findAllByRoleId(roleId);
        if (rows.isEmpty()) {
            return;
        }
        Map<UUID, MenuItem> menus = menuItemRepository.findAllById(
                        rows.stream().map(RoleMenu::getMenuItemId).distinct().toList()).stream()
                .collect(Collectors.toMap(MenuItem::getId, m -> m));
        EffectiveTicks own = tickLookup.ticksOf(caller.userId(), caller.companyId(), caller.roles());
        for (RoleMenu row : rows) {
            MenuItem menu = menus.get(row.getMenuItemId());
            if (menu == null || !switchedMenus.contains(menu.getCode())) {
                continue;
            }
            for (TickAction action : TickAction.values()) {
                if (row.allows(action) && !own.can(menu.getCode(), action)) {
                    String box = action.name().charAt(0) + action.name().substring(1).toLowerCase();
                    throw new BusinessRuleException(
                            "You cannot assign the role %s because it gives %s on %s, which you do not have yourself."
                                    .formatted(roleName, box, menu.getTitle()));
                }
            }
        }
    }

    /** Removing a role changes ticks too: not your own, unless you are an admin. */
    public void requireMayRemove(AuthenticatedUser caller, UUID targetUserId) {
        if (!isAdmin(caller)) {
            requireNotSelf(caller, targetUserId);
        }
    }

    /** The user's roles changed: their next request must see the new ticks. */
    public void rolesChanged(UUID userId) {
        tickLookup.evictUser(userId);
    }

    private static void requireNotSelf(AuthenticatedUser caller, UUID targetUserId) {
        if (caller.userId().equals(targetUserId)) {
            throw new BusinessRuleException("You cannot change your own roles.");
        }
    }

    private static boolean isAdmin(AuthenticatedUser caller) {
        return caller.roles().contains(Roles.COMPANY_ADMIN) || caller.roles().contains(Roles.SUPER_ADMIN)
                || caller.roles().contains(Roles.PLATFORM_ADMIN);
    }
}
