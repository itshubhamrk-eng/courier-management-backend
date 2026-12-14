package com.courier.modules.company.application;

import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.Permission;
import com.courier.modules.company.domain.PermissionAction;
import com.courier.modules.company.domain.PermissionModule;
import com.courier.modules.company.domain.PermissionRepository;
import com.courier.modules.company.domain.PermissionStatus;
import com.courier.modules.company.domain.RolePermission;
import com.courier.modules.company.domain.RolePermissionRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.company.domain.UserPermissionOverride;
import com.courier.modules.company.domain.UserPermissionOverrideRepository;
import com.courier.modules.company.domain.UserRole;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.modules.company.domain.UserStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.courier.shared.exception.BusinessRuleException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Effective-permission resolution and the diff-only override persistence, with
 * repositories and the audit trail mocked.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UserPermissionServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID ROLE_ID = UUID.randomUUID();

    @Mock private CompanyUserRepository userRepository;
    @Mock private UserRoleRepository userRoleRepository;
    @Mock private RolePermissionRepository rolePermissionRepository;
    @Mock private PermissionRepository permissionRepository;
    @Mock private UserPermissionOverrideRepository overrideRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private com.courier.modules.company.domain.UserMenuGrantRepository menuGrantRepository;
    @Mock private com.courier.modules.company.domain.RoleMenuRepository roleMenuRepository;
    @Mock private AuditService auditService;
    @Mock private com.courier.shared.security.TickLookupPort tickLookup;

    private UserPermissionServiceImpl service;
    private User targetUser;
    private Permission shipmentCreate;
    private Permission shipmentRead;
    private MenuItem bookingLeaf;

    @BeforeEach
    void setUp() {
        service = new UserPermissionServiceImpl(userRepository, userRoleRepository,
                rolePermissionRepository, permissionRepository, overrideRepository,
                menuItemRepository, menuGrantRepository, roleMenuRepository, auditService,
                new SwitchedMenus(Set.of()), tickLookup);   // nothing switched unless a test says so
        CompanyContext.setCompanyId(TENANT);

        targetUser = User.builder()
                .email("clerk@acme.test").username("clerk").employeeCode("EMP01")
                .firstName("Ops").lastName("Clerk").passwordHash("h").status(UserStatus.ACTIVE)
                .build();
        targetUser.setId(USER_ID);
        targetUser.setCompanyId(TENANT);
        when(userRepository.findByIdWithinCompany(USER_ID, TENANT)).thenReturn(Optional.of(targetUser));

        shipmentCreate = permission(PermissionModule.SHIPMENT, PermissionAction.CREATE);
        shipmentRead = permission(PermissionModule.SHIPMENT, PermissionAction.READ);
        when(permissionRepository.findAllByModuleOrderByDisplayOrderAsc(PermissionModule.SHIPMENT))
                .thenReturn(List.of(shipmentCreate, shipmentRead));

        UserRole assignment = UserRole.builder().userId(USER_ID).roleId(ROLE_ID).roleCode("BOOKING_OPERATOR").build();
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER_ID)).thenReturn(List.of(assignment));
        // Role default: SHIPMENT_CREATE only, not SHIPMENT_READ.
        RolePermission grant = RolePermission.grant(ROLE_ID, shipmentCreate);
        when(rolePermissionRepository.findAllByRoleIdIn(List.of(ROLE_ID))).thenReturn(List.of(grant));

        when(overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(USER_ID)).thenReturn(List.of());
        when(overrideRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        bookingLeaf = MenuItem.builder().code("booking").title("Shipment Booking")
                .permissionModule(PermissionModule.SHIPMENT).displayOrder(1).active(true).build();
        UUID leafId = UUID.randomUUID();
        bookingLeaf.setId(leafId);
        when(menuItemRepository.findAllById(any())).thenAnswer(i -> {
            List<UUID> ids = i.getArgument(0);
            return ids != null && ids.contains(leafId) ? List.of(bookingLeaf) : List.of();
        });
        when(menuItemRepository.findAllByOrderByDisplayOrderAsc()).thenReturn(List.of(bookingLeaf));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private Permission permission(PermissionModule module, PermissionAction action) {
        Permission p = Permission.builder()
                .permissionCode(module.name() + "_" + action.name())
                .permissionName(action + " " + module).module(module).resource("x").action(action)
                .status(PermissionStatus.ACTIVE).displayOrder(1).build();
        p.setId(UUID.randomUUID());
        return p;
    }

    private void plantedCompanyAdmin() {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, TENANT, "admin@acme.test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private void plantedBranchManager(UUID ownBranchId) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, TENANT, "manager@acme.test", Set.of(Roles.BRANCH_MANAGER), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        User self = User.builder().email("manager@acme.test").username("mgr").employeeCode("EMP02")
                .firstName("B").lastName("M").passwordHash("h").status(UserStatus.ACTIVE).build();
        self.setId(CALLER);
        self.setCompanyId(TENANT);
        self.setBranchId(ownBranchId);
        when(userRepository.findByIdWithinCompany(CALLER, TENANT)).thenReturn(Optional.of(self));
    }

    // ------------------------------------------------------- resolveEffectivePermissionCodes

    @Test
    @DisplayName("with no overrides, effective codes are exactly the role's own")
    void effectiveCodesDefaultToRole() {
        assertThat(service.resolveEffectivePermissionCodes(USER_ID)).containsExactly("SHIPMENT_CREATE");
    }

    @Test
    @DisplayName("a granted override adds a right the role does not have")
    void grantedOverrideAdds() {
        when(overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(USER_ID)).thenReturn(
                List.of(override(shipmentRead, true)));

        assertThat(service.resolveEffectivePermissionCodes(USER_ID))
                .containsExactlyInAnyOrder("SHIPMENT_CREATE", "SHIPMENT_READ");
    }

    @Test
    @DisplayName("a revoked override removes a right the role does have")
    void revokedOverrideRemoves() {
        when(overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(USER_ID)).thenReturn(
                List.of(override(shipmentCreate, false)));

        assertThat(service.resolveEffectivePermissionCodes(USER_ID)).isEmpty();
    }

    private UserPermissionOverride override(Permission permission, boolean granted) {
        return UserPermissionOverride.of(USER_ID, permission, granted);
    }

    // ------------------------------------------------------------------- updateUserPermissions

    @Test
    @DisplayName("granting a right the role lacks creates exactly one override row")
    void updateCreatesOverrideForExtraGrant() {
        plantedCompanyAdmin();

        var result = service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false)));

        assertThat(result.granted()).containsExactly("SHIPMENT_READ");
        assertThat(result.revoked()).isEmpty();
    }

    @Test
    @DisplayName("revoking a right the role grants creates exactly one override row")
    void updateCreatesOverrideForRevoke() {
        plantedCompanyAdmin();

        var result = service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, false, false, false)));

        assertThat(result.revoked()).containsExactly("SHIPMENT_CREATE");
        assertThat(result.granted()).isEmpty();
    }

    @Test
    @DisplayName("requesting exactly the role default leaves no override, and removes a stale one")
    void updateAtRoleDefaultLeavesNoOverride() {
        plantedCompanyAdmin();
        UserPermissionOverride stale = override(shipmentRead, true);
        stale.setId(UUID.randomUUID());
        when(overrideRepository.findAllByUserIdOrderByPermissionCodeAsc(USER_ID)).thenReturn(List.of(stale));

        // Back to exactly the role default: SHIPMENT_CREATE granted (matches role), READ not (matches role).
        var result = service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, false, false, false)));

        assertThat(result.granted()).isEmpty();
        // The stale READ override is reverted (READ goes from effective-true to effective-false).
        assertThat(result.revoked()).containsExactly("SHIPMENT_READ");
        assertThat(stale.isDeleted()).isTrue();
    }

    // ------------------------------------------------------------------- permission ticks

    /** A service for which the "booking" menu is switched to ticks; role ticks: read yes, create no. */
    private UserPermissionServiceImpl switchedService() {
        com.courier.modules.company.domain.RoleMenu roleRow = com.courier.modules.company.domain.RoleMenu.builder()
                .roleId(ROLE_ID).menuItemId(bookingLeaf.getId()).canRead(true).build();
        when(roleMenuRepository.findAllByRoleIdIn(List.of(ROLE_ID))).thenReturn(List.of(roleRow));
        return new UserPermissionServiceImpl(userRepository, userRoleRepository,
                rolePermissionRepository, permissionRepository, overrideRepository,
                menuItemRepository, menuGrantRepository, roleMenuRepository, auditService,
                new SwitchedMenus(Set.of("booking")), tickLookup);
    }

    private com.courier.modules.company.domain.UserMenuGrant savedGrant() {
        var captor = org.mockito.ArgumentCaptor.forClass(com.courier.modules.company.domain.UserMenuGrant.class);
        org.mockito.Mockito.verify(menuGrantRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("switched menu: a box equal to the role's tick is stored as 'follow the role'")
    void boxEqualToRoleDefaultStoredAsNull() {
        plantedCompanyAdmin();

        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, true, true, false, null)));

        var grant = savedGrant();
        assertThat(grant.getCanCreate()).isNull();      // role: no create, asked: no create
        assertThat(grant.getCanRead()).isNull();        // role: read, asked: read
        assertThat(grant.getCanUpdate()).isTrue();      // differs from the role
        assertThat(grant.getCanDelete()).isNull();
        assertThat(grant.getCanDownload()).isNull();
    }

    @Test
    @DisplayName("switched menu: unticking what the role ticks is stored as an explicit no")
    void explicitUntickStoredAsFalse() {
        plantedCompanyAdmin();

        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, false, false, false, false)));

        assertThat(savedGrant().getCanRead()).isFalse();
    }

    @Test
    @DisplayName("switched menu: the Download tick is saved for the user")
    void downloadTickSavedForUser() {
        plantedCompanyAdmin();

        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, true, false, false, true)));

        assertThat(savedGrant().getCanDownload()).isTrue();
    }

    @Test
    @DisplayName("saving a user's ticks drops that user's cached ticks")
    void userSaveEvictsThatUser() {
        plantedCompanyAdmin();

        service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false)));

        org.mockito.Mockito.verify(tickLookup).evictUser(USER_ID);
    }

    @Test
    @DisplayName("a menu not yet switched keeps storing plain values, never 'follow the role'")
    void unswitchedMenuStoresPlainValues() {
        plantedCompanyAdmin();

        service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, false, false, false)));

        var grant = savedGrant();
        assertThat(grant.getCanCreate()).isTrue();
        assertThat(grant.getCanRead()).isFalse();
        assertThat(grant.getCanUpdate()).isFalse();
    }

    @Test
    @DisplayName("switched menu: the module permissions other screens still read keep being synced")
    void switchedMenuStillSyncsModulePermissions() {
        plantedCompanyAdmin();

        var result = switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false, null)));

        assertThat(result.granted()).containsExactly("SHIPMENT_READ");
    }

    @Test
    @DisplayName("the tree says when the user is an admin, so the screen locks every box")
    void treeMarksAnAdmin() {
        plantedCompanyAdmin();
        assertThat(service.getMenuPermissions(USER_ID).admin()).isFalse();

        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER_ID)).thenReturn(List.of(
                com.courier.modules.company.domain.UserRole.builder()
                        .userId(USER_ID).roleId(ROLE_ID).roleCode(Roles.COMPANY_ADMIN).build()));

        assertThat(service.getMenuPermissions(USER_ID).admin()).isTrue();
    }

    @Test
    @DisplayName("switched menu: the tree shows the role's ticks and the user's effective ticks")
    void treeShowsTicksForSwitchedMenu() {
        plantedCompanyAdmin();
        when(menuGrantRepository.findAllByUserId(USER_ID)).thenReturn(List.of(
                com.courier.modules.company.domain.UserMenuGrant.builder().userId(USER_ID)
                        .menuItemId(bookingLeaf.getId()).canDownload(Boolean.TRUE).canRead(null).build()));

        var leaf = switchedService().getMenuPermissions(USER_ID).children().get(0);

        assertThat(leaf.switched()).isTrue();
        assertThat(leaf.tickRoleDefault()).containsEntry(com.courier.shared.security.TickAction.READ, true)
                .containsEntry(com.courier.shared.security.TickAction.DOWNLOAD, false);
        assertThat(leaf.tickEffective()).containsEntry(com.courier.shared.security.TickAction.READ, true)
                .containsEntry(com.courier.shared.security.TickAction.DOWNLOAD, true)
                .containsEntry(com.courier.shared.security.TickAction.CREATE, false);
    }

    // ------------------------------------------------------------------- who may change ticks

    private static final UUID BRANCH = UUID.randomUUID();

    /** Branch manager of the target's branch, holding exactly these ticks on "booking". */
    private void branchManagerHolding(com.courier.shared.security.TickAction... held) {
        plantedBranchManager(BRANCH);
        targetUser.setBranchId(BRANCH);
        when(tickLookup.ticksOf(org.mockito.ArgumentMatchers.eq(CALLER), any(), any()))
                .thenReturn(new com.courier.shared.security.EffectiveTicks(false, false,
                        java.util.Map.of("booking", Set.of(held)), Set.of()));
    }

    @Test
    @DisplayName("a branch manager cannot change their own permissions")
    void branchManagerCannotEditOwnTicks() {
        branchManagerHolding(com.courier.shared.security.TickAction.READ);
        User self = userRepository.findByIdWithinCompany(CALLER, TENANT).orElseThrow();

        assertThatThrownBy(() -> switchedService().updateUserPermissions(self.getId(), List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false, null))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You cannot change your own permissions.");
        org.mockito.Mockito.verify(menuGrantRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    @DisplayName("a branch manager cannot give a tick they do not hold; the message names the box")
    void branchManagerCannotGrantTickTheyLack() {
        branchManagerHolding(com.courier.shared.security.TickAction.READ);

        assertThatThrownBy(() -> switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false, null))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You cannot give Create on Shipment Booking because you do not have it yourself.");
    }

    @Test
    @DisplayName("a refused save stores nothing")
    void refusedSaveStoresNothing() {
        branchManagerHolding(com.courier.shared.security.TickAction.READ);

        assertThatThrownBy(() -> switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, true, false, false, true))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Download");

        org.mockito.Mockito.verify(menuGrantRepository, org.mockito.Mockito.never()).save(any());
        org.mockito.Mockito.verify(overrideRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    @DisplayName("a branch manager can give a tick they hold")
    void branchManagerCanGrantTickTheyHold() {
        branchManagerHolding(com.courier.shared.security.TickAction.READ, com.courier.shared.security.TickAction.UPDATE);

        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, true, true, false, null)));

        assertThat(savedGrant().getCanUpdate()).isTrue();
    }

    @Test
    @DisplayName("a branch manager can untick anything, and may leave a tick the user already has")
    void branchManagerCanUntickAnything() {
        branchManagerHolding();   // holds nothing on this menu

        // The role already ticks Read: sending it unchanged is not "giving" it. Everything else off.
        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), false, true, false, false, false)));

        assertThat(savedGrant().getCanRead()).isNull();
    }

    @Test
    @DisplayName("a company admin is not limited by their own ticks")
    void companyAdminCanGrantAnything() {
        plantedCompanyAdmin();

        switchedService().updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, true, true, true)));

        assertThat(savedGrant().getCanDownload()).isTrue();
    }

    @Test
    @DisplayName("a group menu item id is ignored rather than rejected")
    void updateIgnoresGroupNode() {
        plantedCompanyAdmin();
        MenuItem group = MenuItem.builder().code("shipment-group").title("Shipment Management")
                .permissionModule(null).displayOrder(0).active(true).build();
        UUID groupId = UUID.randomUUID();
        group.setId(groupId);
        when(menuItemRepository.findAllById(any())).thenReturn(List.of(group));

        var result = service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(groupId, true, true, true, true)));

        assertThat(result.granted()).isEmpty();
        assertThat(result.revoked()).isEmpty();
    }

    @Test
    @DisplayName("a branch manager may update their own branch's user")
    void branchManagerUpdatesOwnBranchUser() {
        UUID branchId = UUID.randomUUID();
        targetUser.setBranchId(branchId);
        plantedBranchManager(branchId);

        var result = service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false)));

        assertThat(result.granted()).containsExactly("SHIPMENT_READ");
    }

    @Test
    @DisplayName("a branch manager may not update a user of another branch")
    void branchManagerRefusedForOtherBranch() {
        targetUser.setBranchId(UUID.randomUUID());
        plantedBranchManager(UUID.randomUUID());

        assertThatThrownBy(() -> service.updateUserPermissions(USER_ID, List.of(
                new UserPermissionService.MenuPermissionUpdateItem(bookingLeaf.getId(), true, true, false, false))))
                .isInstanceOf(ForbiddenException.class);
    }

    // --------------------------------------------------------------------- getMenuPermissions

    @Test
    @DisplayName("the annotated tree marks the role default and only the actions the module has")
    void menuTreeAnnotatesRoleDefaultAndAvailability() {
        plantedCompanyAdmin();

        UserPermissionService.MenuPermissionNode root = service.getMenuPermissions(USER_ID);
        UserPermissionService.MenuPermissionNode leaf = root.children().get(0);

        assertThat(leaf.roleDefault()).containsEntry(PermissionAction.CREATE, true);
        assertThat(leaf.roleDefault()).containsEntry(PermissionAction.READ, false);
        // UPDATE/DELETE were never seeded for this module in the mock, so they are absent
        // rather than false — "not offered", not "denied".
        assertThat(leaf.roleDefault()).doesNotContainKey(PermissionAction.UPDATE);
        assertThat(leaf.effective()).isEqualTo(leaf.roleDefault());
        assertThat(leaf.overridden().values()).allMatch(v -> !v);
    }

    // ------------------------------------------------------------- allowedMenuCodes

    private MenuItem second;
    private static final UUID ROLE_TWO = UUID.randomUUID();

    private void withTwoMenusAndTwoRoles() {
        second = MenuItem.builder().code("communication-logs").title("Logs")
                .permissionModule(PermissionModule.NOTIFICATION).displayOrder(2).active(true).build();
        second.setId(UUID.randomUUID());
        when(menuItemRepository.findAllById(any())).thenAnswer(i -> {
            java.util.Collection<UUID> ids = i.getArgument(0);
            return java.util.stream.Stream.of(bookingLeaf, second).filter(m -> ids.contains(m.getId())).toList();
        });
        UserRole one = UserRole.builder().userId(USER_ID).roleId(ROLE_ID).roleCode("A").build();
        UserRole two = UserRole.builder().userId(USER_ID).roleId(ROLE_TWO).roleCode("B").build();
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER_ID)).thenReturn(List.of(one, two));
    }

    private com.courier.modules.company.domain.RoleMenu roleMenu(UUID roleId, MenuItem menu, boolean read) {
        return com.courier.modules.company.domain.RoleMenu.builder()
                .roleId(roleId).menuItemId(menu.getId()).canRead(read).build();
    }

    @Test
    void allowedMenuCodes_isUnionOfRoleMenusAcrossRoles() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                roleMenu(ROLE_ID, bookingLeaf, true), roleMenu(ROLE_TWO, second, true)));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactlyInAnyOrder("booking", "communication-logs");
    }

    @Test
    @DisplayName("a menu decided by ticks is left out of the old assigned-menus list")
    void allowedMenuCodes_leavesOutSwitchedMenus() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                roleMenu(ROLE_ID, bookingLeaf, true), roleMenu(ROLE_TWO, second, true)));

        assertThat(switchedService().allowedMenuCodes(USER_ID)).containsExactly("communication-logs");
    }

    @Test
    @DisplayName("a role holding only rows a tick seed wrote still follows the built-in sidebar rules")
    void menuAssignedRoleCodes_ignoresSeededRowsOnSwitchedMenus() {
        withTwoMenusAndTwoRoles();
        UserPermissionServiceImpl switched = switchedService();
        com.courier.modules.company.domain.RoleMenu seededRow = roleMenu(ROLE_ID, bookingLeaf, true);
        seededRow.setSeeded(true);
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                seededRow, roleMenu(ROLE_TWO, second, true)));

        // Role A holds only a seeded "booking" row (switched); role B holds an unswitched menu.
        assertThat(switched.menuAssignedRoleCodes(USER_ID)).containsExactly("B");
    }

    @Test
    @DisplayName("a role the admin narrowed to switched menus only keeps following its assigned menus")
    void menuAssignedRoleCodes_countsAdminAssignedRowsOnSwitchedMenus() {
        withTwoMenusAndTwoRoles();
        UserPermissionServiceImpl switched = switchedService();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(roleMenu(ROLE_ID, bookingLeaf, true)));

        assertThat(switched.menuAssignedRoleCodes(USER_ID)).containsExactly("A");
    }

    @Test
    void allowedMenuCodes_excludesMenusWithoutReadFlag() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                roleMenu(ROLE_ID, bookingLeaf, true), roleMenu(ROLE_ID, second, false)));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactly("booking");
    }

    @Test
    void allowedMenuCodes_excludesMenusDeniedForThisUser() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                roleMenu(ROLE_ID, bookingLeaf, true), roleMenu(ROLE_TWO, second, true)));
        when(menuGrantRepository.findAllByUserId(USER_ID)).thenReturn(List.of(
                com.courier.modules.company.domain.UserMenuGrant.builder()
                        .userId(USER_ID).menuItemId(bookingLeaf.getId()).canRead(false).build()));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactly("communication-logs");
    }

    @Test
    void allowedMenuCodes_emptyWhenRoleHasNoRoleMenuRows() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of());

        assertThat(service.allowedMenuCodes(USER_ID)).isEmpty();
    }

    private com.courier.modules.company.domain.UserMenuGrant userGrant(MenuItem menu, boolean read) {
        return com.courier.modules.company.domain.UserMenuGrant.builder()
                .userId(USER_ID).menuItemId(menu.getId()).canRead(read).build();
    }

    @Test
    void allowedMenuCodes_addsMenusTickedForThisUserThatTheRoleLacks() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(roleMenu(ROLE_ID, bookingLeaf, true)));
        when(menuGrantRepository.findAllByUserId(USER_ID)).thenReturn(List.of(userGrant(second, true)));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactlyInAnyOrder("booking", "communication-logs");
    }

    @Test
    void allowedMenuCodes_addsUserTickedMenusEvenWhenNoRoleHoldsMenus() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of());
        when(menuGrantRepository.findAllByUserId(USER_ID)).thenReturn(List.of(userGrant(second, true)));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactly("communication-logs");
    }

    @Test
    void allowedMenuCodes_skipsUserTickedMenuThatIsInactive() {
        withTwoMenusAndTwoRoles();
        second.setActive(false);
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(roleMenu(ROLE_ID, bookingLeaf, true)));
        when(menuGrantRepository.findAllByUserId(USER_ID)).thenReturn(List.of(userGrant(second, true)));

        assertThat(service.allowedMenuCodes(USER_ID)).containsExactly("booking");
    }

    @Test
    void menuAssignedRoleCodes_listsOnlyRolesThatHoldMenus() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of(
                roleMenu(ROLE_ID, bookingLeaf, true), roleMenu(ROLE_TWO, second, false)));

        assertThat(service.menuAssignedRoleCodes(USER_ID)).containsExactly("A");
    }

    @Test
    void menuAssignedRoleCodes_emptyWhenNoRoleHasMenus() {
        withTwoMenusAndTwoRoles();
        when(roleMenuRepository.findAllByRoleIdIn(any())).thenReturn(List.of());

        assertThat(service.menuAssignedRoleCodes(USER_ID)).isEmpty();
    }

    @Test
    void allowedMenuCodes_emptyWhenUserHasNoRoles() {
        when(userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(USER_ID)).thenReturn(List.of());

        assertThat(service.allowedMenuCodes(USER_ID)).isEmpty();
    }
}
