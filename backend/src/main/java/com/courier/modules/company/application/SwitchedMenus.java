package com.courier.modules.company.application;

import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * Menu codes whose module is decided by permission ticks. A menu not listed here still
 * follows the older role / module-permission rules. Each module's switch-over adds its codes.
 */
@Component
public class SwitchedMenus {

    private static final Set<String> BUILT_IN = Set.of(
            // Shipments
            "booking", "quick-booking", "business-booking", "consignment-booking", "shipment-search", "track",
            // Finance
            "branch-wallet", "wallet-transactions", "topup-requests", "wallet-recharge-report", "finance-reports");

    /**
     * Menus every signed-in user may read, whatever their roles: holding Read here is not a
     * grant of the module (Track never needed the shipment-read permission), so these menus
     * neither need a role row nor feed the module-permission sync. One user can still be
     * unticked.
     */
    private static final Set<String> OPEN_TO_ALL = Set.of("track");

    public static boolean isOpenToAll(String menuCode) {
        return OPEN_TO_ALL.contains(menuCode);
    }

    private final Set<String> codes;

    public SwitchedMenus() {
        this(BUILT_IN);
    }

    /** For tests: pretend these menus are switched. */
    public SwitchedMenus(Set<String> codes) {
        this.codes = java.util.Collections.unmodifiableSortedSet(new TreeSet<>(codes));
    }

    public boolean contains(String menuCode) {
        return codes.contains(menuCode);
    }

    /** Sorted by code. */
    public Set<String> all() {
        return codes;
    }
}
