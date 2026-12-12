package com.courier.modules.company.application;

import java.util.Set;

/**
 * Menu codes whose module is decided by permission ticks. A menu not listed here still
 * follows the older role / module-permission rules. Each module's switch-over adds its codes.
 */
public final class SwitchedMenus {

    private static final Set<String> CODES = Set.of();

    private SwitchedMenus() {
    }

    public static boolean contains(String menuCode) {
        return CODES.contains(menuCode);
    }

    public static Set<String> all() {
        return CODES;
    }
}
