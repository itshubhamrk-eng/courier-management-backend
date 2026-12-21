package com.courier.modules.finance.application;

import com.courier.shared.security.Roles;

/**
 * The permission-tick checks of the Finance menus, one per action, shared by the controllers and
 * services so both say the same thing. See {@code docs/superpowers/plans/finance-tick-map.md}.
 * Branch reach (own branch, or every branch for staff with none) is decided inside the services.
 */
public final class FinanceTicks {

    /** Wallet and its summary: any Finance screen that shows a wallet. */
    public static final String VIEW_WALLET =
            "@ticks.canAny('branch-wallet:READ', 'wallet-transactions:READ', 'finance-reports:READ')";

    public static final String VIEW_TRANSACTIONS =
            "@ticks.canAny('branch-wallet:READ', 'wallet-transactions:READ')";

    /** Every branch's summary (the Finance Report's company table). */
    public static final String VIEW_ALL_BRANCHES =
            "@ticks.canAny('finance-reports:READ', 'branch-wallet:READ')";

    /**
     * A platform operator never moves a company's money: a recharge or credit they made would be
     * indistinguishable in the ledger from the branch's own. Ticks alone would let them (admins
     * pass every tick), so the money checks exclude the platform tier explicitly.
     */
    private static final String NOT_PLATFORM =
            " and !hasRole('" + Roles.SUPER_ADMIN + "') and !hasRole('" + Roles.PLATFORM_ADMIN + "')";

    /** Paying into a branch wallet. */
    public static final String RECHARGE = "@ticks.can('branch-wallet', 'CREATE')" + NOT_PLATFORM;

    /** Manual credit of any amount: Update on Branch Wallet only (approving a top-up has its own way in). */
    public static final String CREDIT = "@ticks.can('branch-wallet', 'UPDATE')" + NOT_PLATFORM;

    public static final String DEBIT = "@ticks.can('branch-wallet', 'UPDATE')" + NOT_PLATFORM;

    public static final String VIEW_RECHARGE_REPORT = "@ticks.can('wallet-recharge-report', 'READ')";

    public static final String RECHECK_RECHARGE = "@ticks.can('wallet-recharge-report', 'UPDATE')";

    public static final String RAISE_TOPUP = "@ticks.can('topup-requests', 'CREATE')";

    public static final String VIEW_TOPUPS = "@ticks.can('topup-requests', 'READ')";

    public static final String DECIDE_TOPUP = "@ticks.can('topup-requests', 'UPDATE')" + NOT_PLATFORM;

    private FinanceTicks() {
    }
}
