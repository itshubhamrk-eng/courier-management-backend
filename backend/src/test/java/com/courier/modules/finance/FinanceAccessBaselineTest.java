package com.courier.modules.finance;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.company.domain.DefaultRoleCatalog.RoleDefinition;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What each built-in role could do in Finance before the group moved to permission ticks, kept
 * as a checked-in file, and the proof that the role rule of {@code V193__finance_tick_seed.sql}
 * gives every one of them the same.
 *
 * <p>"Today" is what a person can really do: the sidebar's built-in rule (role in the leaf's
 * {@code roles} <em>and</em> the leaf's permission) together with the server check behind it.
 * <ul>
 *   <li>wallet / transactions: role in ACCOUNTS_DESK (company admin, finance user, branch
 *       manager, accounts) and {@code WALLET_READ}; the server read is open to any user;</li>
 *   <li>top-up list: as the wallet, and the server's {@code BRANCH_WRITERS} (company admin,
 *       branch manager);</li>
 *   <li>recharge: the wallet page and {@code WALLET_RECHARGE} (the button's rule);</li>
 *   <li>request top-up: the wallet page and branch manager (the button's rule and the server's);</li>
 *   <li>approve top-up, credit, debit: company admin only;</li>
 *   <li>recharge report: finance roles or branch manager, and {@code WALLET_READ};</li>
 *   <li>finance report: company admin, finance user or accounts, and {@code REPORT_READ}.</li>
 * </ul>
 */
class FinanceAccessBaselineTest {

    private static final Set<String> ACCOUNTS_DESK = Set.of(Roles.COMPANY_ADMIN,
            DefaultRoleCatalog.FINANCE_USER, Roles.BRANCH_MANAGER, DefaultRoleCatalog.ACCOUNTS);
    private static final Set<String> TOPUP_SERVER = Set.of(Roles.COMPANY_ADMIN, Roles.BRANCH_MANAGER);
    private static final Set<String> RECHARGE_REPORT = Set.of(Roles.COMPANY_ADMIN,
            DefaultRoleCatalog.FINANCE_USER, Roles.BRANCH_MANAGER);
    private static final Set<String> FINANCE_REPORT = Set.of(Roles.COMPANY_ADMIN,
            DefaultRoleCatalog.FINANCE_USER, DefaultRoleCatalog.ACCOUNTS);

    record Access(boolean viewWallet, boolean viewTransactions, boolean viewTopups, boolean recharge,
                  boolean requestTopup, boolean approveTopup, boolean creditDebit,
                  boolean viewRechargeReport, boolean viewFinanceReport) {
        String json() {
            return "{\"viewWallet\": " + viewWallet + ", \"viewTransactions\": " + viewTransactions
                    + ", \"viewTopups\": " + viewTopups + ", \"recharge\": " + recharge
                    + ", \"requestTopup\": " + requestTopup + ", \"approveTopup\": " + approveTopup
                    + ", \"creditDebit\": " + creditDebit + ", \"viewRechargeReport\": " + viewRechargeReport
                    + ", \"viewFinanceReport\": " + viewFinanceReport + "}";
        }
    }

    /** The rules before the switch. */
    static Access today(String role, Set<String> permissions) {
        boolean admin = Roles.COMPANY_ADMIN.equals(role);
        boolean wallet = ACCOUNTS_DESK.contains(role) && permissions.contains("WALLET_READ");
        return new Access(
                wallet,
                wallet,
                wallet && TOPUP_SERVER.contains(role),
                wallet && permissions.contains("WALLET_RECHARGE"),
                wallet && (Roles.BRANCH_MANAGER.equals(role) || admin),
                admin,
                admin,
                RECHARGE_REPORT.contains(role) && permissions.contains("WALLET_READ"),
                FINANCE_REPORT.contains(role) && permissions.contains("REPORT_READ"));
    }

    /** The role rule of V193 for a role with no menus assigned, written as the SQL is. */
    static Map<String, Set<TickAction>> seededTicks(String role, Set<String> permissions) {
        boolean wallet = permissions.contains("WALLET_READ");
        boolean desk = wallet && ACCOUNTS_DESK.contains(role);
        boolean topups = desk && TOPUP_SERVER.contains(role);
        Map<String, Set<TickAction>> ticks = new LinkedHashMap<>();
        Set<TickAction> bw = EnumSet.noneOf(TickAction.class);
        if (desk) {
            bw.add(TickAction.READ);
            bw.add(TickAction.DOWNLOAD);
            if (permissions.contains("WALLET_RECHARGE")) bw.add(TickAction.CREATE);
        }
        if (!bw.isEmpty()) ticks.put("branch-wallet", bw);
        if (desk) ticks.put("wallet-transactions", EnumSet.of(TickAction.READ, TickAction.DOWNLOAD));
        if (topups) ticks.put("topup-requests", EnumSet.of(TickAction.READ, TickAction.CREATE));
        if (wallet && RECHARGE_REPORT.contains(role)) {
            ticks.put("wallet-recharge-report", EnumSet.of(TickAction.READ, TickAction.UPDATE, TickAction.DOWNLOAD));
        }
        if (permissions.contains("REPORT_READ") && FINANCE_REPORT.contains(role)) {
            ticks.put("finance-reports", EnumSet.of(TickAction.READ, TickAction.DOWNLOAD));
        }
        return ticks;
    }

    /** The rules after the switch (see docs/superpowers/plans/finance-tick-map.md). */
    static Access byTicks(Map<String, Set<TickAction>> ticks) {
        Set<TickAction> wallet = ticks.getOrDefault("branch-wallet", Set.of());
        Set<TickAction> topups = ticks.getOrDefault("topup-requests", Set.of());
        return new Access(
                wallet.contains(TickAction.READ),
                ticks.getOrDefault("wallet-transactions", Set.of()).contains(TickAction.READ),
                topups.contains(TickAction.READ),
                wallet.contains(TickAction.CREATE),
                topups.contains(TickAction.CREATE),
                topups.contains(TickAction.UPDATE),
                wallet.contains(TickAction.UPDATE),
                ticks.getOrDefault("wallet-recharge-report", Set.of()).contains(TickAction.READ),
                ticks.getOrDefault("finance-reports", Set.of()).contains(TickAction.READ));
    }

    private static Set<String> permissionsOf(RoleDefinition definition) {
        return DefaultRoleCatalog.permissionsFor(definition, Map.of());
    }

    private static String matrix() {
        Map<String, Access> rows = new TreeMap<>();
        for (RoleDefinition definition : DefaultRoleCatalog.definitions()) {
            rows.put(definition.code(), today(definition.code(), permissionsOf(definition)));
        }
        rows.put("(custom role, no permissions)", today("CUSTOM", Set.of()));
        StringBuilder json = new StringBuilder("{\n");
        int i = 0;
        for (Map.Entry<String, Access> row : rows.entrySet()) {
            json.append("  \"").append(row.getKey()).append("\": ").append(row.getValue().json())
                    .append(++i < rows.size() ? ",\n" : "\n");
        }
        return json.append("}\n").toString();
    }

    @Test
    @DisplayName("what each built-in role can do in Finance is the checked-in baseline")
    void matrixEqualsTheCheckedInBaseline() throws IOException {
        String actual = matrix();
        Path out = Path.of("target", "finance-baseline.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, actual, StandardCharsets.UTF_8);

        try (InputStream expected = getClass().getResourceAsStream("/finance-baseline.json")) {
            assertThat(expected).as("src/test/resources/finance-baseline.json").isNotNull();
            assertThat(actual).isEqualTo(new String(expected.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("the seeded ticks give every built-in role exactly what it had")
    void seededTicksKeepEveryRolesAccess() {
        for (RoleDefinition definition : DefaultRoleCatalog.definitions()) {
            if (Roles.COMPANY_ADMIN.equals(definition.code())) {
                continue; // an admin passes every tick whatever is stored
            }
            Set<String> permissions = permissionsOf(definition);
            assertThat(byTicks(seededTicks(definition.code(), permissions)))
                    .as(definition.code())
                    .isEqualTo(today(definition.code(), permissions));
        }
        assertThat(byTicks(seededTicks("CUSTOM", Set.of())))
                .isEqualTo(today("CUSTOM", Set.of()));
    }
}
