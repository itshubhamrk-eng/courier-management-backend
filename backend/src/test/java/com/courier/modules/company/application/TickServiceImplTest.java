package com.courier.modules.company.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.courier.modules.company.domain.CompanyMenuLock;
import com.courier.modules.company.domain.CompanyMenuLockRepository;
import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.RoleMenu;
import com.courier.modules.company.domain.RoleMenuRepository;
import com.courier.modules.company.domain.UserMenuGrant;
import com.courier.modules.company.domain.UserMenuGrantRepository;
import com.courier.modules.company.domain.UserRole;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TickServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID ROLE_A = UUID.randomUUID();
    private static final UUID ROLE_B = UUID.randomUUID();
    private static final Set<String> OPERATOR = Set.of(Roles.OPERATOR);

    @Mock private UserRoleRepository userRoleRepository;
    @Mock private RoleMenuRepository roleMenuRepository;
    @Mock private UserMenuGrantRepository userMenuGrantRepository;
    @Mock private CompanyMenuLockRepository companyMenuLockRepository;
    @Mock private MenuItemRepository menuItemRepository;

    private final List<RoleMenu> roleRows = new ArrayList<>();
    private final List<UserMenuGrant> userRows = new ArrayList<>();
    private final List<CompanyMenuLock> locks = new ArrayList<>();
    private final List<MenuItem> menus = new ArrayList<>();

    private TickServiceImpl service;
    private MenuItem shipments;
    private MenuItem booking;
    private MenuItem search;

    @BeforeEach
    void setUp() {
        service = new TickServiceImpl(userRoleRepository, roleMenuRepository, userMenuGrantRepository,
                companyMenuLockRepository, menuItemRepository);
        shipments = menu("shipments", null, false);
        booking = menu("booking", shipments.getId(), true);
        search = menu("shipment-search", shipments.getId(), true);

        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER)).thenReturn(List.of(
                UserRole.builder().userId(USER).roleId(ROLE_A).roleCode("A").build(),
                UserRole.builder().userId(USER).roleId(ROLE_B).roleCode("B").build()));
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenAnswer(i -> List.copyOf(roleRows));
        when(userMenuGrantRepository.findAllByUserId(USER)).thenAnswer(i -> List.copyOf(userRows));
        when(companyMenuLockRepository.findAllByCompanyId(COMPANY)).thenAnswer(i -> List.copyOf(locks));
        when(menuItemRepository.findAll()).thenAnswer(i -> List.copyOf(menus));
    }

    @Test
    void unionOfTwoRoles() {
        roleRow(ROLE_A, booking, false);
        roleRow(ROLE_B, booking, true);

        EffectiveTicks ticks = service.ticksOf(USER, COMPANY, OPERATOR);

        assertThat(ticks.can("booking", TickAction.READ)).isTrue();
        assertThat(ticks.can("booking", TickAction.CREATE)).isFalse();
    }

    @Test
    void explicitFalseBeatsRole() {
        roleRow(ROLE_A, booking, true);
        userRows.add(UserMenuGrant.builder().userId(USER).menuItemId(booking.getId())
                .canRead(Boolean.FALSE).build());

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void explicitTrueBeatsUntickedRole() {
        roleRow(ROLE_A, booking, true);
        userRows.add(UserMenuGrant.builder().userId(USER).menuItemId(booking.getId())
                .canDownload(Boolean.TRUE).build());

        EffectiveTicks ticks = service.ticksOf(USER, COMPANY, OPERATOR);

        assertThat(ticks.can("booking", TickAction.DOWNLOAD)).isTrue();
        assertThat(ticks.can("booking", TickAction.READ)).isTrue();   // null box follows the role
    }

    @Test
    void nullBoxFollowsRoleChange() {
        RoleMenu row = roleRow(ROLE_A, booking, true);
        userRows.add(UserMenuGrant.builder().userId(USER).menuItemId(booking.getId()).build());
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isTrue();

        row.setCanRead(false);
        service.evictCompany(COMPANY);

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void secondCallWithin60sHitsCache() {
        roleRow(ROLE_A, booking, true);

        service.ticksOf(USER, COMPANY, OPERATOR);
        service.ticksOf(USER, COMPANY, OPERATOR);

        org.mockito.Mockito.verify(userMenuGrantRepository, org.mockito.Mockito.times(1)).findAllByUserId(USER);
    }

    @Test
    void evictUserReloads() {
        RoleMenu row = roleRow(ROLE_A, booking, true);
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isTrue();

        row.setCanRead(false);
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isTrue();   // still cached
        service.evictUser(USER);

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void cacheExpiresAfter60Seconds() {
        long[] now = {0L};
        service.setNanoClock(() -> now[0]);
        RoleMenu row = roleRow(ROLE_A, booking, true);
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isTrue();
        row.setCanRead(false);

        now[0] = java.time.Duration.ofSeconds(59).toNanos();
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isTrue();
        now[0] = java.time.Duration.ofSeconds(61).toNanos();
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void roleChangeInTokenIsNotServedFromAnotherRolesCache() {
        assertThat(service.ticksOf(USER, COMPANY, Set.of(Roles.COMPANY_ADMIN)).can("booking", TickAction.READ)).isTrue();

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void companyAdminHasEverything() {
        EffectiveTicks ticks = service.ticksOf(USER, COMPANY, Set.of(Roles.COMPANY_ADMIN));

        assertThat(ticks.can("booking", TickAction.DELETE)).isTrue();
        assertThat(ticks.can("shipment-search", TickAction.DOWNLOAD)).isTrue();
    }

    @Test
    void lockedMenuDeniesCompanyAdmin() {
        locks.add(CompanyMenuLock.builder().companyId(COMPANY).menuCode("booking").build());

        assertThat(service.ticksOf(USER, COMPANY, Set.of(Roles.COMPANY_ADMIN))
                .can("booking", TickAction.READ)).isFalse();
        assertThat(service.ticksOf(USER, COMPANY, Set.of(Roles.SUPER_ADMIN))
                .can("booking", TickAction.READ)).isTrue();
        assertThat(service.ticksOf(USER, COMPANY, Set.of(Roles.PLATFORM_ADMIN))
                .can("booking", TickAction.READ)).isTrue();
    }

    @Test
    void lockedGroupLocksItsChildren() {
        locks.add(CompanyMenuLock.builder().companyId(COMPANY).menuCode("shipments").build());
        roleRow(ROLE_A, search, true);

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("shipment-search", TickAction.READ)).isFalse();
        assertThat(service.ticksOf(USER, COMPANY, Set.of(Roles.COMPANY_ADMIN))
                .can("shipment-search", TickAction.READ)).isFalse();
    }

    @Test
    void unknownMenuDeniedForNonAdmin() {
        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("no-such-menu", TickAction.READ)).isFalse();
    }

    @Test
    void userWithNoRolesAndNoRowsHasNothing() {
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER)).thenReturn(List.of());

        assertThat(service.ticksOf(USER, COMPANY, Set.of()).can("booking", TickAction.READ)).isFalse();
    }

    @Test
    void everyoneHoldsReadOnTrackEvenWithNoRoles() {
        menu("track", shipments.getId(), true);
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER)).thenReturn(List.of());

        EffectiveTicks ticks = service.ticksOf(USER, COMPANY, Set.of());

        assertThat(ticks.can("track", TickAction.READ)).isTrue();
        assertThat(ticks.can("track", TickAction.DOWNLOAD)).isFalse();
    }

    @Test
    void trackUntickedForOneUserIsDenied() {
        MenuItem track = menu("track", shipments.getId(), true);
        userRows.add(UserMenuGrant.builder().userId(USER).menuItemId(track.getId())
                .canRead(Boolean.FALSE).build());

        assertThat(service.ticksOf(USER, COMPANY, OPERATOR).can("track", TickAction.READ)).isFalse();
    }

    private RoleMenu roleRow(UUID roleId, MenuItem menu, boolean read) {
        RoleMenu row = RoleMenu.builder().roleId(roleId).menuItemId(menu.getId()).canRead(read).build();
        roleRows.add(row);
        return row;
    }

    private MenuItem menu(String code, UUID parentId, boolean leaf) {
        MenuItem item = MenuItem.builder().code(code).title(code).parentId(parentId).leaf(leaf).build();
        if (item.getId() == null) {
            item.setId(UUID.randomUUID());
        }
        menus.add(item);
        return item;
    }
}
