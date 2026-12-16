package com.courier.modules.company.application;

import com.courier.modules.company.application.command.RoleMenuItem;
import com.courier.modules.company.domain.CompanyRole;
import com.courier.modules.company.domain.CompanyRoleRepository;
import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.Permission;
import com.courier.modules.company.domain.PermissionAction;
import com.courier.modules.company.domain.PermissionModule;
import com.courier.modules.company.domain.PermissionRepository;
import com.courier.modules.company.domain.PermissionStatus;
import com.courier.modules.company.domain.RoleMenu;
import com.courier.modules.company.domain.RoleMenuRepository;
import com.courier.modules.company.domain.RolePermission;
import com.courier.modules.company.domain.RolePermissionRepository;
import com.courier.modules.company.domain.RoleStatus;
import com.courier.modules.company.domain.RoleType;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RoleMenuServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock private CompanyRoleRepository roleRepository;
    @Mock private RoleMenuRepository roleMenuRepository;
    @Mock private MenuItemRepository menuItemRepository;
    @Mock private PermissionRepository permissionRepository;
    @Mock private RolePermissionRepository rolePermissionRepository;
    @Mock private RolePermissionService rolePermissionService;
    @Mock private com.courier.shared.security.TickLookupPort tickLookup;

    private RoleMenuServiceImpl service;
    private CompanyRole role;
    private MenuItem tickets;
    private MenuItem communication;
    private MenuItem group;
    private Permission notifRead;
    private Permission notifCreate;
    private Permission shipmentRead;
    private Permission notifExport;
    private Permission manifestRead;
    private Permission manifestDispatch;
    private MenuItem dispatch;
    private MenuItem hubDispatch;
    private Permission hubOutScan;
    private MenuItem track;
    private MenuItem search;
    private final List<RoleMenu> stored = new ArrayList<>();
    private final List<RolePermission> held = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new RoleMenuServiceImpl(roleRepository, roleMenuRepository, menuItemRepository,
                permissionRepository, rolePermissionRepository, rolePermissionService, tickLookup,
                new SwitchedMenus(java.util.Set.of("shipment-search", "track")));
        CompanyContext.setCompanyId(COMPANY);

        role = CompanyRole.builder().roleCode("CRM").roleName("CRM")
                .roleType(RoleType.OPERATIONS).status(RoleStatus.ACTIVE).build();
        role.setCompanyId(COMPANY);
        when(roleRepository.findByIdWithinCompany(role.getId(), COMPANY)).thenReturn(Optional.of(role));

        tickets = menu("support-tickets", PermissionModule.NOTIFICATION);
        communication = menu("communication-logs", PermissionModule.NOTIFICATION);
        group = menu("support", null);
        dispatch = menu("dispatch", PermissionModule.MANIFEST);
        hubDispatch = menu("hub-manifest-dispatch", PermissionModule.MANIFEST);
        track = menu("track", PermissionModule.SHIPMENT);
        search = menu("shipment-search", PermissionModule.SHIPMENT);
        when(menuItemRepository.findAllById(any())).thenAnswer(i -> {
            Collection<UUID> ids = i.getArgument(0);
            return List.of(tickets, communication, group, dispatch, hubDispatch, track, search).stream()
                    .filter(m -> ids.contains(m.getId())).toList();
        });

        notifRead = permission(PermissionModule.NOTIFICATION, PermissionAction.READ);
        notifCreate = permission(PermissionModule.NOTIFICATION, PermissionAction.CREATE);
        shipmentRead = permission(PermissionModule.SHIPMENT, PermissionAction.READ);
        notifExport = permission(PermissionModule.NOTIFICATION, PermissionAction.EXPORT);
        manifestRead = permission(PermissionModule.MANIFEST, PermissionAction.READ);
        manifestDispatch = permission(PermissionModule.MANIFEST, PermissionAction.DISPATCH);
        hubOutScan = permission(PermissionModule.HUB, PermissionAction.OUT_SCAN);
        when(permissionRepository.findAllByPermissionCodeIn(any())).thenAnswer(i -> {
            Collection<String> codes = i.getArgument(0);
            return List.of(notifRead, notifCreate, shipmentRead, notifExport, manifestRead, manifestDispatch, hubOutScan).stream()
                    .filter(p -> codes.contains(p.getPermissionCode())).toList();
        });

        when(roleMenuRepository.findAllByRoleId(role.getId())).thenAnswer(i -> List.copyOf(stored));
        when(roleMenuRepository.saveAll(any())).thenAnswer(i -> i.getArgument(0));
        when(rolePermissionRepository.findAllByRoleIdOrderByPermissionCodeAsc(role.getId()))
                .thenAnswer(i -> List.copyOf(held));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    void replace_storesOneRowPerTickedMenu_andDropsUnticked() {
        RoleMenu old = stored(communication, true, false, false, false);

        service.replace(role.getId(), List.of(item(tickets, true, false, false, false)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(RoleMenu::getMenuItemId)
                .contains(tickets.getId()).doesNotContain(group.getId());
        // Hard delete: a soft-deleted row would still hold the (role, menu) unique key and
        // make re-ticking that menu later fail with a duplicate-key conflict.
        verify(roleMenuRepository).deleteAll(List.of(old));
    }

    @Test
    void replace_savesTheDownloadTick() {
        service.replace(role.getId(), List.of(
                new RoleMenuItem(tickets.getId(), false, true, false, false, true)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).singleElement().satisfies(row -> {
            assertThat(row.isCanDownload()).isTrue();
            assertThat(row.isCanRead()).isTrue();
        });
    }

    @Test
    void replace_downloadAloneStillHoldsTheMenuWithRead() {
        List<RoleMenuItem> result = service.replace(role.getId(), List.of(
                new RoleMenuItem(tickets.getId(), false, false, false, false, true)));

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.canDownload()).isTrue();
            assertThat(item.canRead()).isTrue();
        });
    }

    @Test
    void replace_dropsEveryCachedUserOfTheCompany() {
        service.replace(role.getId(), List.of(item(tickets, true, false, false, false)));

        verify(tickLookup).evictCompany(COMPANY);
    }

    @Test
    void get_returnsTheDownloadTick() {
        RoleMenu row = stored(tickets, true, false, false, false);
        row.setCanDownload(true);

        assertThat(service.get(role.getId())).singleElement()
                .satisfies(item -> assertThat(item.canDownload()).isTrue());
    }

    @Test
    void replace_treatsAnAllFalseItemAsUnticked() {
        service.replace(role.getId(), List.of(item(tickets, false, false, false, false)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).isEmpty();
    }

    @Test
    void replace_grantsModulePermissionsForTickedActions() {
        service.replace(role.getId(), List.of(item(tickets, true, true, false, false)));

        assertThat(finalCodes()).contains("NOTIFICATION_READ", "NOTIFICATION_CREATE");
    }

    @Test
    void replace_keepsModulePermissionWhenAnotherTickedMenuSameModuleStillNeedsIt() {
        stored(tickets, true, false, false, false);
        stored(communication, true, false, false, false);
        held.add(RolePermission.grant(role.getId(), notifRead));

        service.replace(role.getId(), List.of(item(tickets, true, false, false, false)));

        assertThat(finalCodes()).contains("NOTIFICATION_READ");
    }

    @Test
    void replace_revokesModulePermissionWhenNoTickedMenuNeedsIt_butLeavesOtherModules() {
        stored(communication, true, false, false, false);
        held.add(RolePermission.grant(role.getId(), notifRead));
        held.add(RolePermission.grant(role.getId(), shipmentRead));

        service.replace(role.getId(), List.of());

        assertThat(finalCodes()).containsExactly("SHIPMENT_READ");
    }

    @Test
    void replace_keepsPermissionsThisScreenHasNoTickFor() {
        // Saving used to drop e.g. MANIFEST_DISPATCH, and Manifest Finalization then answered
        // "You do not have permission".
        stored(communication, true, false, false, false);
        held.add(RolePermission.grant(role.getId(), notifRead));
        held.add(RolePermission.grant(role.getId(), notifExport));

        service.replace(role.getId(), List.of());

        assertThat(finalCodes()).containsExactly("NOTIFICATION_EXPORT");
    }

    @Test
    void replace_grantsDispatchWithTheManifestFinalizationMenu() {
        service.replace(role.getId(), List.of(item(dispatch, true, false, false, false)));

        assertThat(finalCodes()).contains("MANIFEST_READ", "MANIFEST_DISPATCH");
    }

    @Test
    void replace_grantsDispatchAndOutScanWithTheHubManifestDispatchMenu() {
        // Hub Manifest Dispatch out-scans then dispatches; without these its Dispatch button
        // answered "You do not have permission to perform this action".
        service.replace(role.getId(), List.of(item(hubDispatch, true, false, true, false)));

        assertThat(finalCodes()).contains("MANIFEST_DISPATCH", "HUB_OUT_SCAN");
    }

    @Test
    void replace_alwaysGrantsReadWhenAnyActionIsTicked() {
        service.replace(role.getId(), List.of(item(tickets, false, true, false, false)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).singleElement().satisfies(row -> {
            assertThat(row.isCanRead()).isTrue();
            assertThat(row.isCanCreate()).isTrue();
        });
        assertThat(finalCodes()).contains("NOTIFICATION_READ", "NOTIFICATION_CREATE");
    }

    @Test
    void replace_trackReadDoesNotGrantTheShipmentReadPermission() {
        service.replace(role.getId(), List.of(item(track, true, false, false, false)));

        assertThat(finalCodes()).doesNotContain("SHIPMENT_READ");
    }

    @Test
    void replace_doesNotForceReadOnAMenuDecidedByTicks() {
        service.replace(role.getId(), List.of(item(search, false, false, true, false)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).singleElement().satisfies(row -> {
            assertThat(row.isCanRead()).isFalse();
            assertThat(row.isCanUpdate()).isTrue();
        });
    }

    @Test
    void replace_ignoresGroupMenus() {
        service.replace(role.getId(), List.of(item(group, true, true, true, true)));

        ArgumentCaptor<List<RoleMenu>> saved = ArgumentCaptor.forClass(List.class);
        verify(roleMenuRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).isEmpty();
    }

    @Test
    void replace_rejectsARoleOfAnotherCompany() {
        UUID foreign = UUID.randomUUID();

        assertThatThrownBy(() -> service.replace(foreign, List.of()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ helpers

    private List<String> finalCodes() {
        ArgumentCaptor<Collection<String>> codes = ArgumentCaptor.forClass(Collection.class);
        verify(rolePermissionService).assign(eq(role.getId()), codes.capture(), eq(true));
        return List.copyOf(codes.getValue());
    }

    private RoleMenu stored(MenuItem menu, boolean read, boolean create, boolean update, boolean delete) {
        RoleMenu row = RoleMenu.builder().roleId(role.getId()).menuItemId(menu.getId())
                .canRead(read).canCreate(create).canUpdate(update).canDelete(delete).build();
        stored.add(row);
        return row;
    }

    private RoleMenuItem item(MenuItem menu, boolean read, boolean create, boolean update, boolean delete) {
        return new RoleMenuItem(menu.getId(), create, read, update, delete);
    }

    private MenuItem menu(String code, PermissionModule module) {
        return MenuItem.builder().code(code).title(code).permissionModule(module).build();
    }

    private Permission permission(PermissionModule module, PermissionAction action) {
        Permission permission = Permission.builder().module(module).action(action)
                .status(PermissionStatus.ACTIVE).build();
        permission.applyInvariants();
        return permission;
    }
}
