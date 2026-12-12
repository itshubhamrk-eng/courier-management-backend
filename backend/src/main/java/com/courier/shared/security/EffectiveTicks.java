package com.courier.shared.security;

import java.util.Map;
import java.util.Set;

/**
 * What one user may do, menu by menu.
 *
 * @param platform    SUPER_ADMIN or platform admin: passes every check, locks included
 * @param admin       COMPANY_ADMIN: passes every check except on a menu locked for the company
 * @param byMenu      for everyone else: the ticked actions per menu code
 * @param lockedMenus menu codes locked for the company (a locked group locks its children)
 */
public record EffectiveTicks(boolean platform, boolean admin, Map<String, Set<TickAction>> byMenu,
                             Set<String> lockedMenus) {

    public boolean can(String menuCode, TickAction action) {
        if (platform) {
            return true;
        }
        if (lockedMenus.contains(menuCode)) {
            return false;
        }
        if (admin) {
            return true;
        }
        return byMenu.getOrDefault(menuCode, Set.of()).contains(action);
    }
}
