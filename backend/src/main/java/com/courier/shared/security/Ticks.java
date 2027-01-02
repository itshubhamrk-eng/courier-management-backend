package com.courier.shared.security;

import java.util.Arrays;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Permission-tick checks for {@code @PreAuthorize}:
 *
 * <pre>
 * &#64;PreAuthorize("@ticks.can('booking', 'CREATE')")
 * &#64;PreAuthorize("@ticks.canAny('booking:READ', 'shipment-search:READ')")
 * </pre>
 *
 * A misspelt action throws instead of quietly allowing or denying.
 */
@Component("ticks")
@RequiredArgsConstructor
public class Ticks {

    private final TickLookupPort lookup;

    /** May the signed-in user do {@code action} on the menu {@code menuCode}? */
    public boolean can(String menuCode, String action) {
        TickAction tick = TickAction.valueOf(action);
        return SecurityUtils.getCurrentUser()
                .map(user -> lookup.ticksOf(user.userId(), user.companyId(), user.roles()).can(menuCode, tick))
                .orElse(false);
    }

    /** True when any {@code "menu:ACTION"} pair is ticked. */
    public boolean canAny(String... menuColonAction) {
        boolean allowed = false;
        for (String pair : menuColonAction) {
            int colon = pair.lastIndexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("Expected 'menu:ACTION' but got '" + pair + "'");
            }
            // Check every pair (no early exit) so a misspelt later pair still fails loudly.
            allowed |= can(pair.substring(0, colon), pair.substring(colon + 1));
        }
        return allowed;
    }

    /**
     * Like {@link #can}, but a user holding {@code role} needs no tick. A menu locked for the
     * whole company stays closed to them too.
     */
    public boolean canOrRole(String menuCode, String action, String role) {
        return can(menuCode, action) || SecurityUtils.getCurrentUser()
                .filter(user -> user.roles().contains(role))
                .map(user -> !lookup.ticksOf(user.userId(), user.companyId(), user.roles())
                        .lockedMenus().contains(menuCode))
                .orElse(false);
    }

    /**
     * Like {@link #canAny}, but a mobile app session of a user with a branch or hub needs no
     * tick (see {@link MobileOperations}). A menu locked for the whole company stays closed.
     */
    public boolean canAnyOrInApp(String... menuColonAction) {
        return canAny(menuColonAction) || SecurityUtils.getCurrentUser()
                .filter(user -> user.permissions().contains(MobileOperations.AUTHORITY))
                .map(user -> lookup.ticksOf(user.userId(), user.companyId(), user.roles()).lockedMenus())
                .map(locked -> Arrays.stream(menuColonAction)
                        .anyMatch(pair -> !locked.contains(pair.substring(0, pair.lastIndexOf(':')))))
                .orElse(false);
    }
}
