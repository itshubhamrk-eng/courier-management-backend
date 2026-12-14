package com.courier.modules.company.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RoleAssignmentTickGuardTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID STAFF = UUID.randomUUID();
    private static final UUID ROLE = UUID.randomUUID();

    private final TickLookupPort tickLookup = mock(TickLookupPort.class);
    private final RoleMenuRepository roleMenuRepository = mock(RoleMenuRepository.class);
    private final MenuItemRepository menuItemRepository = mock(MenuItemRepository.class);
    private RoleAssignmentTickGuard guard;
    private MenuItem search;
    private MenuItem manifest;

    @BeforeEach
    void setUp() {
        guard = new RoleAssignmentTickGuard(tickLookup, roleMenuRepository, menuItemRepository,
                new SwitchedMenus(Set.of("shipment-search")));
        search = MenuItem.builder().code("shipment-search").title("Shipment Search").build();
        manifest = MenuItem.builder().code("manifest").title("Manifest").build();
        when(menuItemRepository.findAllById(any())).thenReturn(List.of(search, manifest));
    }

    private AuthenticatedUser caller(String role) {
        return new AuthenticatedUser(CALLER, COMPANY, "bm@x.test", Set.of(role), Set.of(), "t");
    }

    private void callerHolds(Map<String, Set<TickAction>> ticks) {
        when(tickLookup.ticksOf(any(), any(), any())).thenReturn(new EffectiveTicks(false, false, ticks, Set.of()));
    }

    private void roleGives(MenuItem menu, boolean read, boolean delete) {
        when(roleMenuRepository.findAllByRoleId(ROLE)).thenReturn(List.of(
                RoleMenu.builder().roleId(ROLE).menuItemId(menu.getId()).canRead(read).canDelete(delete).build()));
    }

    @Test
    void refusesARoleThatGivesATickTheCallerLacks_namingTheBox() {
        callerHolds(Map.of("shipment-search", Set.of(TickAction.READ)));
        roleGives(search, true, true);

        assertThatThrownBy(() -> guard.requireMayAssign(caller(Roles.BRANCH_MANAGER), STAFF, ROLE, "Supervisor"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You cannot assign the role Supervisor because it gives Delete on Shipment Search, "
                        + "which you do not have yourself.");
    }

    @Test
    void allowsARoleWhoseTicksTheCallerHolds() {
        callerHolds(Map.of("shipment-search", Set.of(TickAction.READ, TickAction.DELETE)));
        roleGives(search, true, true);

        assertThatCode(() -> guard.requireMayAssign(caller(Roles.BRANCH_MANAGER), STAFF, ROLE, "Supervisor"))
                .doesNotThrowAnyException();
    }

    @Test
    void ignoresMenusNotDecidedByTicksYet() {
        callerHolds(Map.of());
        roleGives(manifest, true, true);

        assertThatCode(() -> guard.requireMayAssign(caller(Roles.BRANCH_MANAGER), STAFF, ROLE, "Supervisor"))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesChangingYourOwnRoles() {
        callerHolds(Map.of("shipment-search", Set.of(TickAction.values())));
        roleGives(search, true, false);

        assertThatThrownBy(() -> guard.requireMayAssign(caller(Roles.BRANCH_MANAGER), CALLER, ROLE, "Supervisor"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You cannot change your own roles.");
    }

    @Test
    void companyAdminMayAssignAnything_evenToThemselves() {
        roleGives(search, true, true);

        assertThatCode(() -> guard.requireMayAssign(caller(Roles.COMPANY_ADMIN), CALLER, ROLE, "Supervisor"))
                .doesNotThrowAnyException();
    }

    @Test
    void roleChangeDropsTheUsersCachedTicks() {
        guard.rolesChanged(STAFF);

        verify(tickLookup).evictUser(STAFF);
    }
}
