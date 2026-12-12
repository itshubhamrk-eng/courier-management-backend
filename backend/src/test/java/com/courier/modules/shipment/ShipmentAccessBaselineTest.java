package com.courier.modules.shipment;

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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What each built-in role could do with shipments before the module moved to permission
 * ticks, kept as a checked-in file, and the proof that the ticks seeded by
 * {@code V178__shipment_tick_seed.sql} give every one of them the same.
 *
 * <p>The rules below are the pre-switch server checks of {@code ShipmentServiceImpl}:
 * book = {@code hasAuthority('SHIPMENT_CREATE')}; edit = {@code WRITERS or SHIPMENT_UPDATE};
 * cancel = {@code WRITERS or SHIPMENT_DELETE}, with {@code WRITERS} = company admin, branch
 * manager, operator.
 */
class ShipmentAccessBaselineTest {

    private static final Set<String> WRITERS = Set.of(Roles.COMPANY_ADMIN, Roles.BRANCH_MANAGER, Roles.OPERATOR);
    private static final Set<String> BOOKING_MENUS =
            Set.of("booking", "quick-booking", "business-booking", "consignment-booking");

    record Access(boolean book, boolean edit, boolean cancel) {
        String json() {
            return "{\"book\": " + book + ", \"edit\": " + edit + ", \"cancel\": " + cancel + "}";
        }
    }

    /** The server rules before the switch. */
    static Access today(String roleCode, Set<String> permissions) {
        boolean writer = WRITERS.contains(roleCode);
        return new Access(
                permissions.contains("SHIPMENT_CREATE"),
                writer || permissions.contains("SHIPMENT_UPDATE"),
                writer || permissions.contains("SHIPMENT_DELETE"));
    }

    /** The role rule of V178, for a role that had no ticks stored: menu code to ticked boxes. */
    static Map<String, Set<TickAction>> seededTicks(String roleCode, Set<String> permissions) {
        boolean writer = WRITERS.contains(roleCode);
        Map<String, Set<TickAction>> ticks = new LinkedHashMap<>();
        for (String menu : BOOKING_MENUS) {
            if (permissions.contains("SHIPMENT_CREATE")) {
                ticks.put(menu, EnumSet.of(TickAction.CREATE, TickAction.READ));
            }
        }
        Set<TickAction> search = EnumSet.noneOf(TickAction.class);
        if (permissions.contains("SHIPMENT_READ")) {
            search.add(TickAction.READ);
            search.add(TickAction.DOWNLOAD);
        }
        if (writer || permissions.contains("SHIPMENT_UPDATE")) {
            search.add(TickAction.UPDATE);
        }
        if (writer || permissions.contains("SHIPMENT_DELETE")) {
            search.add(TickAction.DELETE);
        }
        if (!search.isEmpty()) {
            ticks.put("shipment-search", search);
        }
        ticks.put("track", EnumSet.of(TickAction.READ));
        return ticks;
    }

    /** The server rules after the switch. */
    static Access byTicks(Map<String, Set<TickAction>> ticks) {
        boolean book = BOOKING_MENUS.stream()
                .anyMatch(menu -> ticks.getOrDefault(menu, Set.of()).contains(TickAction.CREATE));
        Set<TickAction> search = ticks.getOrDefault("shipment-search", Set.of());
        return new Access(book, search.contains(TickAction.UPDATE), search.contains(TickAction.DELETE));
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
    @DisplayName("what each built-in role can do with shipments is the checked-in baseline")
    void matrixEqualsTheCheckedInBaseline() throws IOException {
        String actual = matrix();
        Path out = Path.of("target", "shipment-baseline.json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, actual, StandardCharsets.UTF_8);

        try (InputStream expected = getClass().getResourceAsStream("/shipment-baseline.json")) {
            assertThat(expected).as("src/test/resources/shipment-baseline.json").isNotNull();
            assertThat(actual).isEqualTo(new String(expected.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("the seeded ticks give every built-in role exactly what it had")
    void seededTicksKeepEveryRolesAccess() {
        for (RoleDefinition definition : DefaultRoleCatalog.definitions()) {
            Set<String> permissions = permissionsOf(definition);
            assertThat(byTicks(seededTicks(definition.code(), permissions)))
                    .as(definition.code())
                    .isEqualTo(today(definition.code(), permissions));
        }
        assertThat(byTicks(seededTicks("CUSTOM", Set.of()))).isEqualTo(new Access(false, false, false));
    }
}
