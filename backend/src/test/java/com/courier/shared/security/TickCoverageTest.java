package com.courier.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.application.SwitchedMenus;
import com.courier.modules.shipment.application.ShipmentServiceImpl;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Keeps permission ticks honest as modules are switched over. Fails, naming the method, when a
 * tick check names a menu or action that does not exist, when a switched menu is checked
 * nowhere, or when a method of a switched class has no access check at all.
 *
 * <p>Switching a module: add its menu codes to {@link SwitchedMenus}, its service class to
 * {@link #SWITCHED_CLASSES}, and annotate its methods; this test tells you what is missing.
 */
class TickCoverageTest {

    /** Classes whose every public method must carry an access check or {@link PublicEndpoint}. */
    private static final List<Class<?>> SWITCHED_CLASSES = List.of(ShipmentServiceImpl.class,
            com.courier.modules.finance.application.WalletTopupRequestServiceImpl.class,
            com.courier.modules.finance.api.BranchWalletController.class,
            com.courier.modules.finance.api.TopupRequestController.class);

    /** Switched menus with no server action of their own: the screen only reads, and reading is
     *  gated by the sidebar and route guard. Each needs a reason. */
    private static final Map<String, String> SCREEN_ONLY_MENUS = Map.of(
            "track", "Track only reads; shipment reads are not on ticks yet (sidebar + route guard gate it)");

    /** {@code @ticks.can('menu', 'ACTION')}, or {@code canOrRole} with a role name after them. */
    private static final Pattern CAN = Pattern.compile(
            "@ticks\\.can(?:OrRole)?\\(\\s*'([^']*)'\\s*,\\s*'([^']*)'\\s*(?:,\\s*'[A-Z_]+'\\s*)?\\)");
    private static final Pattern CAN_ANY = Pattern.compile("@ticks\\.canAny(?:OrInApp)?\\(([^)]*)\\)");
    private static final Pattern PAIR = Pattern.compile("'([^':]*):([^':]*)'");

    private record Check(String where, String menu, String action) { }

    @Test
    void everyTickCheckNamesAnExistingMenuAndAction() throws Exception {
        String menuSeeds = menuMigrations();
        Set<String> actions = new TreeSet<>(Arrays.stream(TickAction.values()).map(Enum::name).toList());
        List<String> problems = new ArrayList<>();
        for (Check c : allTickChecks(problems)) {
            if (!menuSeeds.contains("'" + c.menu() + "'")) {
                problems.add(c.where() + ": unknown menu '" + c.menu() + "'");
            }
            if (!actions.contains(c.action())) {
                problems.add(c.where() + ": unknown action '" + c.action() + "'");
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void everySwitchedMenuIsCheckedSomewhere() throws Exception {
        Set<String> checked = new TreeSet<>();
        allTickChecks(new ArrayList<>()).forEach(c -> checked.add(c.menu()));
        List<String> unchecked = new SwitchedMenus().all().stream()
                .filter(code -> !checked.contains(code) && !SCREEN_ONLY_MENUS.containsKey(code))
                .toList();
        assertThat(unchecked).as("switched menus that no @ticks check names").isEmpty();
        assertThat(SCREEN_ONLY_MENUS.keySet()).as("screen-only menus must be switched menus")
                .allMatch(new SwitchedMenus()::contains);
    }

    @Test
    void everyPublicMethodOfASwitchedClassIsCheckedOrMarkedPublic() {
        List<String> open = new ArrayList<>();
        for (Class<?> type : SWITCHED_CLASSES) {
            boolean classLevel = type.isAnnotationPresent(PreAuthorize.class);
            for (Method m : type.getDeclaredMethods()) {
                if (!Modifier.isPublic(m.getModifiers()) || m.isSynthetic() || m.isBridge()) {
                    continue;
                }
                PublicEndpoint marker = m.getAnnotation(PublicEndpoint.class);
                boolean marked = marker != null && !marker.value().isBlank();
                if (!classLevel && !m.isAnnotationPresent(PreAuthorize.class) && !marked) {
                    open.add(type.getSimpleName() + "." + m.getName());
                }
            }
        }
        assertThat(open).as("public methods with neither @PreAuthorize nor @PublicEndpoint(reason)").isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private static List<Check> allTickChecks(List<String> problems) throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) -> !reader.getClassMetadata().isInterface());
        List<Check> checks = new ArrayList<>();
        for (BeanDefinition def : scanner.findCandidateComponents("com.courier")) {
            Class<?> type = Class.forName(def.getBeanClassName(), false, TickCoverageTest.class.getClassLoader());
            PreAuthorize onClass = type.getAnnotation(PreAuthorize.class);
            if (onClass != null) {
                parse(type.getSimpleName(), onClass.value(), checks, problems);
            }
            for (Method m : type.getDeclaredMethods()) {
                PreAuthorize pre = m.getAnnotation(PreAuthorize.class);
                if (pre != null) {
                    parse(type.getSimpleName() + "." + m.getName(), pre.value(), checks, problems);
                }
            }
        }
        return checks;
    }

    private static void parse(String where, String expression, List<Check> into, List<String> problems) {
        if (!expression.contains("@ticks")) {
            return;
        }
        String rest = expression;
        Matcher can = CAN.matcher(expression);
        while (can.find()) {
            into.add(new Check(where, can.group(1), can.group(2)));
        }
        rest = CAN.matcher(rest).replaceAll("");
        Matcher any = CAN_ANY.matcher(expression);
        while (any.find()) {
            Matcher pair = PAIR.matcher(any.group(1));
            int found = 0;
            while (pair.find()) {
                into.add(new Check(where, pair.group(1), pair.group(2)));
                found++;
            }
            if (found == 0 || found != any.group(1).split(",").length) {
                problems.add(where + ": canAny arguments must each be 'menu:ACTION' — " + any.group(1));
            }
        }
        rest = CAN_ANY.matcher(rest).replaceAll("");
        if (rest.contains("@ticks")) {
            problems.add(where + ": tick check this test cannot read — " + expression);
        }
    }

    /** Every migration that inserts menu_items rows, concatenated: a menu code must be quoted in one. */
    private static String menuMigrations() throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
            for (Path file : files.sorted().toList()) {
                String sql = Files.readString(file, StandardCharsets.UTF_8);
                // Only migrations that create menu rows count: a seed that merely names a code
                // (V178 names all six) must not make an unknown code look known.
                if (sql.contains("INSERT INTO menu_items")) {
                    all.append(sql).append('\n');
                }
            }
        }
        assertThat(all).as("menu_items migrations found").isNotEmpty();
        return all.toString();
    }
}
