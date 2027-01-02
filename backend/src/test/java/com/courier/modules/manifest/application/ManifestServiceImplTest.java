package com.courier.modules.manifest.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.application.command.UpdateManifestCommand;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.manifest.domain.Vehicle;
import com.courier.modules.manifest.domain.VehicleStatus;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Manifest create/dispatch orchestration, with Shipment/Vehicle/User all mocked — mirrors
 * {@code shipment.application.ShipmentServiceImplTest}'s shape. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManifestServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();

    @Mock private ManifestRepository manifestRepository;
    @Mock private ShipmentService shipmentService;
    @Mock private VehicleService vehicleService;
    @Mock private UserService userService;
    @Mock private AuditService auditService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private com.courier.modules.company.application.CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.communication.application.CommunicationSettingService communicationSettingService;
    @Mock private com.courier.modules.communication.application.provider.SmsProvider smsProvider;
    @Mock private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Mock private com.courier.modules.manifest.domain.BranchDirectoryPort branchDirectory;
    @Mock private com.courier.modules.manifest.domain.HubOutScanRecordPort hubOutScanRecord;

    private ManifestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ManifestServiceImpl(manifestRepository, shipmentService, vehicleService,
                userService, auditService, ewayBillService, companySettingsService,
                communicationSettingService, smsProvider, passwordEncoder, objectMapper,
                branchDirectory, hubOutScanRecord);
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        when(manifestRepository.save(any(Manifest.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("create attaches every shipment id, one call per id, through the shipment module's own seam")
    void createAttachesEveryShipment() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(s1, s2), "remarks"));

        assertThat(created.getStatus()).isEqualTo(ManifestStatus.CREATED);
        assertThat(created.getBookingBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(created.getDestinationCity()).isEqualTo("Pune");
        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");
        verify(shipmentService).attachToManifest(s2, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");
    }

    @Test
    @DisplayName("create with hubTransfer attaches through the hub path when the delivery branch is a hub")
    void createHubTransferAttachesViaHub() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);
        when(branchDirectory.findBranch(DELIVERY_BRANCH, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(DELIVERY_BRANCH, COMPANY, "HUB", true)));

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(s1), null, true));

        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune", true);
    }

    private void grantHubOutScan() {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        java.util.List<org.springframework.security.core.GrantedAuthority> auths =
                new java.util.ArrayList<>(principal.authorities());
        auths.add(new org.springframework.security.core.authority.SimpleGrantedAuthority("HUB_OUT_SCAN"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, auths));
    }

    private CreateManifestCommand createCmd(List<UUID> ids, List<UUID> out) {
        return new CreateManifestCommand(BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                ids, null, false, com.courier.modules.shipment.domain.FlowType.STANDARD,
                null, null, null, null, out);
    }

    @Test
    @DisplayName("create records out-scans for the scanned shipments")
    void createRecordsOutScansForScannedShipments() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        grantHubOutScan();

        Manifest created = service.create(createCmd(List.of(s1, s2), List.of(s1)));

        verify(hubOutScanRecord).record(created.getId(), created.getManifestNumber(), BOOKING_BRANCH,
                java.util.Collections.singletonMap(s1, null), CALLER);
    }

    @Test
    @DisplayName("create refuses an out-scan for a shipment not on the manifest")
    void createRefusesOutScanNotOnManifest() {
        UUID s1 = UUID.randomUUID();
        UUID s3 = UUID.randomUUID();
        grantHubOutScan();

        assertThatThrownBy(() -> service.create(createCmd(List.of(s1), List.of(s3))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Out-scanned shipments must be on this manifest.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("create refuses out-scans without the HUB_OUT_SCAN permission")
    void createRefusesOutScanWithoutPermission() {
        UUID s1 = UUID.randomUUID();

        assertThatThrownBy(() -> service.create(createCmd(List.of(s1), List.of(s1))))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
                .hasMessage("Hub Out Scan permission is needed to out-scan while creating.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("create with a null or empty out-scan list never records")
    void createWithoutOutScanListNeverRecords() {
        UUID s1 = UUID.randomUUID();

        service.create(createCmd(List.of(s1), null));
        service.create(createCmd(List.of(s1), List.of()));

        org.mockito.Mockito.verifyNoInteractions(hubOutScanRecord);
    }

    private static final UUID VEHICLE = UUID.randomUUID();

    private Manifest openManifest(UUID... shipmentIds) {
        Manifest m = Manifest.builder().manifestNumber("M-1").bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(DELIVERY_BRANCH).destinationCity("Pune").build();
        m.setVersion(3L);
        when(manifestRepository.findByIdWithinCompany(m.getId(), COMPANY)).thenReturn(java.util.Optional.of(m));
        List<com.courier.modules.shipment.domain.Shipment> on = java.util.Arrays.stream(shipmentIds).map(id -> {
            var s = new com.courier.modules.shipment.domain.Shipment();
            s.setId(id);
            return s;
        }).toList();
        when(shipmentService.findManifestCreatedShipments(m.getId())).thenReturn(on);
        return m;
    }

    private void branchIs(UUID id, String type) {
        when(branchDirectory.findBranch(id, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(id, COMPANY, type, true)));
    }

    private void vehicleActive(boolean active) {
        var vehicle = org.mockito.Mockito.mock(com.courier.modules.manifest.domain.Vehicle.class);
        when(vehicle.isActive()).thenReturn(active);
        when(vehicleService.getById(VEHICLE)).thenReturn(vehicle);
    }

    private Manifest createHubManifestWithOutScan(UUID s1, UUID s2, List<UUID> out, List<UUID> recorded) {
        grantHubOutScan();
        branchIs(BOOKING_BRANCH, "HUB");
        org.mockito.Mockito.doAnswer(inv -> {
            recorded.addAll(inv.<java.util.Map<UUID, Integer>>getArgument(3).keySet());
            return null;
        }).when(hubOutScanRecord).record(any(), any(), any(), org.mockito.ArgumentMatchers.anyMap(), any());
        Manifest created = service.create(createCmd(List.of(s1, s2), out));
        when(manifestRepository.findByIdWithinCompany(created.getId(), COMPANY))
                .thenReturn(Optional.of(created));
        List<Shipment> ready = java.util.stream.Stream.of(s1, s2).map(id -> {
            Shipment s = new Shipment();
            s.setId(id);
            return s;
        }).toList();
        when(shipmentService.findManifestCreatedShipments(created.getId())).thenReturn(ready);
        vehicleActive(true);
        return created;
    }

    private Manifest dispatchIt(Manifest m) {
        return service.dispatch(m.getId(), VEHICLE, null, "Ravi", "9876543210", null, null, null, null, null, null);
    }

    @Test
    @DisplayName("create with out-scan ids records ledger rows and then dispatch passes for a hub manifest")
    void createOutScannedHubManifestCanDispatch() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        List<UUID> recorded = new java.util.ArrayList<>();
        Manifest created = createHubManifestWithOutScan(s1, s2, List.of(s1, s2), recorded);

        assertThat(recorded).containsExactlyInAnyOrder(s1, s2);
        Manifest dispatched = dispatchIt(created);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        verify(shipmentService).transitionToDispatched(anyList(), eq(created.getId()), eq(VEHICLE), eq(BOOKING_BRANCH));
    }

    @Test
    @DisplayName("create out-scanning only some shipments still lets a hub manifest dispatch (2027-01-02)")
    void createPartiallyOutScannedHubManifestStillDispatches() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        List<UUID> recorded = new java.util.ArrayList<>();
        Manifest created = createHubManifestWithOutScan(s1, s2, List.of(s1), recorded);

        assertThat(recorded).containsExactly(s1);
        assertThat(dispatchIt(created).getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    @DisplayName("outScannedCount returns the ledger's scanned count")
    void outScannedCountDelegates() {
        UUID id = UUID.randomUUID();
        when(hubOutScanRecord.countScanned(COMPANY, id)).thenReturn(7);
        assertThat(service.outScannedCount(id)).isEqualTo(7);
    }

    private static com.courier.modules.manifest.application.command.UpdateManifestCommand edit(
            UUID destination, List<UUID> shipments, long version) {
        return new com.courier.modules.manifest.application.command.UpdateManifestCommand(
                destination, shipments, " Ravi ", "98", VEHICLE, new java.math.BigDecimal("500"), version);
    }

    @Test
    @DisplayName("create saves the driver, vehicle and hire charge without dispatching")
    void createSavesTripDetails() {
        vehicleActive(true);
        Manifest created = service.create(new CreateManifestCommand(BOOKING_BRANCH, DELIVERY_BRANCH,
                DeliveryMode.BRANCH_DELIVERY, null, List.of(UUID.randomUUID()), null, false,
                com.courier.modules.shipment.domain.FlowType.STANDARD, " Ravi ", "98", VEHICLE, java.math.BigDecimal.TEN));

        assertThat(created.getStatus()).isEqualTo(ManifestStatus.CREATED);
        assertThat(created.getDriverName()).isEqualTo("Ravi");
        assertThat(created.getVehicleId()).isEqualTo(VEHICLE);
        assertThat(created.getHireCharge()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("update saves a bag count, and keeps it when the edit leaves it out")
    void updateSavesAndKeepsBagCount() {
        UUID s1 = UUID.randomUUID();
        Manifest m = openManifest(s1);
        branchIs(DELIVERY_BRANCH, "BRANCH");
        vehicleActive(true);
        when(manifestRepository.save(any(Manifest.class))).thenAnswer(inv -> inv.getArgument(0));

        service.update(m.getId(), new UpdateManifestCommand(DELIVERY_BRANCH, List.of(s1), "Ravi", "9876543210", VEHICLE, null, 3L, 4));
        assertThat(m.getBagCount()).isEqualTo(4);

        service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(s1), m.getVersion()));
        assertThat(m.getBagCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("update to the same destination only moves the shipments that differ")
    void updateMovesOnlyTheDifference() {
        UUID keep = UUID.randomUUID();
        UUID drop = UUID.randomUUID();
        UUID add = UUID.randomUUID();
        Manifest m = openManifest(keep, drop);
        branchIs(DELIVERY_BRANCH, "BRANCH");
        vehicleActive(true);

        Manifest saved = service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(keep, add), 3));

        verify(shipmentService).detachFromManifest(drop, m.getId());
        verify(shipmentService, org.mockito.Mockito.never()).detachFromManifest(keep, m.getId());
        verify(shipmentService).attachToManifest(add, m.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune", false);
        assertThat(saved.getDriverName()).isEqualTo("Ravi");
        assertThat(saved.getVehicleId()).isEqualTo(VEHICLE);
    }

    @Test
    @DisplayName("update to a new destination reloads every shipment, as a hub transfer when it is a hub")
    void updateReroutes() {
        UUID s1 = UUID.randomUUID();
        UUID hub = UUID.randomUUID();
        Manifest m = openManifest(s1);
        branchIs(hub, "HUB");
        vehicleActive(true);

        Manifest saved = service.update(m.getId(), edit(hub, List.of(s1), 3));

        var order = org.mockito.Mockito.inOrder(shipmentService);
        order.verify(shipmentService).detachFromManifest(s1, m.getId());
        order.verify(shipmentService).attachToManifest(s1, m.getId(), BOOKING_BRANCH, hub, null, true);
        assertThat(saved.getDeliveryBranchId()).isEqualTo(hub);
    }

    @Test
    @DisplayName("update refuses a dispatched manifest, a stale copy, no shipments and an inactive vehicle")
    void updateRefusals() {
        UUID s1 = UUID.randomUUID();
        Manifest m = openManifest(s1);
        branchIs(DELIVERY_BRANCH, "BRANCH");
        vehicleActive(false);

        assertThatThrownBy(() -> service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(s1), 2)))
                .isInstanceOf(org.springframework.orm.ObjectOptimisticLockingFailureException.class);
        assertThatThrownBy(() -> service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(), 3)))
                .hasMessageContaining("at least one shipment");
        assertThatThrownBy(() -> service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(s1), 3)))
                .hasMessageContaining("not active");
        m.setStatus(ManifestStatus.DISPATCHED);
        assertThatThrownBy(() -> service.update(m.getId(), edit(DELIVERY_BRANCH, List.of(s1), 3)))
                .hasMessageContaining("no longer be edited");
    }

    @Test
    @DisplayName("create with hubTransfer refuses a delivery branch that is not a hub")
    void createHubTransferRefusesNonHub() {
        when(branchDirectory.findBranch(DELIVERY_BRANCH, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(DELIVERY_BRANCH, COMPANY, "BRANCH", true)));

        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null, true)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not a hub");
        verify(manifestRepository, never()).save(any());
    }

    private void branchIs(UUID id, String type, boolean directAllowed) {
        when(branchDirectory.findBranch(id, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(id, COMPANY, type, true, directAllowed)));
    }

    @Test
    @DisplayName("a CP without approval cannot send branch to branch")
    void cpWithoutApprovalRefused() {
        branchIs(BOOKING_BRANCH, "CP", false);
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null, false)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("only send to a hub");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("an approved CP may send to another CP but not to a non-CP branch")
    void approvedCpOnlyToCp() {
        branchIs(BOOKING_BRANCH, "CP", true);
        branchIs(DELIVERY_BRANCH, "BRANCH", true);
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null, false)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("another channel partner");

        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);
        branchIs(DELIVERY_BRANCH, "CP", false);
        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(s1), null, false));
        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");
    }

    @Test
    @DisplayName("create refuses an empty shipment list")
    void createRefusesEmptyShipmentList() {
        assertThatThrownBy(() -> service.create(
                new CreateManifestCommand(BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.BRANCH_DELIVERY, "Pune",
                        List.of(), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at least one shipment");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("create defaults to BRANCH_DELIVERY when deliveryMode is omitted")
    void createDefaultsToBranchDelivery() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, null, "Pune", List.of(s1), null));

        assertThat(created.getDeliveryMode()).isEqualTo(DeliveryMode.BRANCH_DELIVERY);
    }

    @Test
    @DisplayName("create refuses BRANCH_DELIVERY with no delivery branch")
    void createRefusesBranchDeliveryWithoutBranch() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, null, DeliveryMode.BRANCH_DELIVERY, "Pune", List.of(UUID.randomUUID()), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("delivery branch");
    }

    @Test
    @DisplayName("create refuses DIRECT_COMPANY_DELIVERY with a delivery branch")
    void createRefusesDirectDeliveryWithBranch() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(
                BOOKING_BRANCH, DELIVERY_BRANCH, DeliveryMode.DIRECT_COMPANY_DELIVERY, "Pune",
                List.of(UUID.randomUUID()), null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Direct Company Delivery");
    }

    @Test
    @DisplayName("create allows DIRECT_COMPANY_DELIVERY with no delivery branch, attaching with a null one")
    void createAllowsDirectDeliveryWithNoBranch() {
        UUID s1 = UUID.randomUUID();
        when(manifestRepository.existsByCompanyIdAndManifestNumber(eq(COMPANY), any())).thenReturn(false);

        Manifest created = service.create(new CreateManifestCommand(
                BOOKING_BRANCH, null, DeliveryMode.DIRECT_COMPANY_DELIVERY, "Pune", List.of(s1), null));

        assertThat(created.getDeliveryMode()).isEqualTo(DeliveryMode.DIRECT_COMPANY_DELIVERY);
        assertThat(created.getDeliveryBranchId()).isNull();
        verify(shipmentService).attachToManifest(s1, created.getId(), BOOKING_BRANCH, null, "Pune");
    }

    @Test
    @DisplayName("delete takes every shipment off a created manifest and cancels it")
    void deleteDetachesShipmentsAndCancels() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        Manifest m = openManifest(s1, s2);

        service.delete(m.getId());

        verify(shipmentService).detachFromManifest(s1, m.getId());
        verify(shipmentService).detachFromManifest(s2, m.getId());
        assertThat(m.getStatus()).isEqualTo(ManifestStatus.CANCELLED);
        verify(manifestRepository).save(m);
    }

    @Test
    @DisplayName("delete refuses a manifest already dispatched")
    void deleteRefusesDispatched() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));

        assertThatThrownBy(() -> service.delete(manifest.getId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("can no longer be deleted");
        verify(shipmentService, never()).detachFromManifest(any(), any());
    }

    private Manifest dispatchedManifest(Shipment... onIt) {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdForUpdate(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        for (Shipment s : onIt) {
            if (s.getStatus() == ShipmentStatus.DISPATCHED) s.setManifestId(manifest.getId());
        }
        when(shipmentService.findCarriedByManifestIds(List.of(manifest.getId())))
                .thenReturn(java.util.Map.of(manifest.getId(), List.of(onIt)));
        return manifest;
    }

    private static Shipment carried(String number, ShipmentStatus status) {
        return Shipment.builder().shipmentNumber(number).status(status).build();
    }

    @Test
    @DisplayName("cancelDispatched takes every shipment back and cancels the manifest")
    void cancelDispatchedTakesShipmentsBack() {
        Shipment a = carried("650685", ShipmentStatus.DISPATCHED);
        Shipment b = carried("650636", ShipmentStatus.DISPATCHED);
        Manifest m = dispatchedManifest(a, b);

        Manifest result = service.cancelDispatched(m.getId(), "  Wrong branch ");

        assertThat(result.getStatus()).isEqualTo(ManifestStatus.CANCELLED);
        verify(shipmentService).undoDispatch(a.getId(), m.getId(), "Wrong branch");
        verify(shipmentService).undoDispatch(b.getId(), m.getId(), "Wrong branch");
        verify(manifestRepository).save(m);
    }

    @Test
    @DisplayName("cancelDispatched refuses once any shipment was received, and moves none")
    void cancelDispatchedRefusesAfterReceive() {
        Manifest m = dispatchedManifest(carried("650685", ShipmentStatus.DISPATCHED),
                carried("650636", ShipmentStatus.IN_SCAN));

        assertThatThrownBy(() -> service.cancelDispatched(m.getId(), "Wrong branch"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("650636");
        assertThat(m.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        verify(shipmentService, never()).undoDispatch(any(), any(), any());
    }

    @Test
    @DisplayName("cancelDispatched refuses a shipment received at a hub and sent on again on another manifest")
    void cancelDispatchedRefusesShipmentOnALaterManifest() {
        Shipment movedOn = carried("650685", ShipmentStatus.DISPATCHED);
        Manifest m = dispatchedManifest(movedOn);
        movedOn.setManifestId(UUID.randomUUID());

        assertThatThrownBy(() -> service.cancelDispatched(m.getId(), "Wrong branch"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("650685");
        verify(shipmentService, never()).undoDispatch(any(), any(), any());
    }

    @Test
    @DisplayName("cancelDispatched refuses when In Scan already counted some packages of a shipment")
    void cancelDispatchedRefusesPartlyReceived() {
        Manifest m = dispatchedManifest(carried("650657", ShipmentStatus.DISPATCHED));
        when(shipmentService.partlyReceivedOn(m.getId())).thenReturn(List.of("650657"));

        assertThatThrownBy(() -> service.cancelDispatched(m.getId(), "Wrong branch"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("some packages already received — 650657");
        assertThat(m.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        verify(shipmentService, never()).undoDispatch(any(), any(), any());
    }

    @Test
    @DisplayName("summaryStats leaves a cancelled manifest's load and expenses out")
    void summaryStatsSkipsCancelled() {
        Manifest live = existingManifest(ManifestStatus.DISPATCHED);
        live.setFuelCost(new java.math.BigDecimal("100"));
        Manifest cancelled = existingManifest(ManifestStatus.CANCELLED);
        cancelled.setFuelCost(new java.math.BigDecimal("999"));
        when(manifestRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(live, cancelled));
        when(shipmentService.findCarriedByManifestIds(any())).thenReturn(java.util.Map.of());

        var stats = service.summaryStats(new com.courier.modules.manifest.domain.ManifestCriteria(
                null, null, null, null, null, false, null, null));

        verify(shipmentService).findCarriedByManifestIds(List.of(live.getId()));
        assertThat(stats.totalTripExpenses()).isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("cancelDispatched needs a reason and a manifest that is on the road")
    void cancelDispatchedNeedsReasonAndDispatchedStatus() {
        Manifest m = dispatchedManifest(carried("650685", ShipmentStatus.DISPATCHED));
        assertThatThrownBy(() -> service.cancelDispatched(m.getId(), " "))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("reason");

        for (ManifestStatus status : List.of(ManifestStatus.CREATED, ManifestStatus.COMPLETED, ManifestStatus.CANCELLED)) {
            Manifest other = existingManifest(status);
            when(manifestRepository.findByIdForUpdate(other.getId(), COMPANY)).thenReturn(Optional.of(other));
            assertThatThrownBy(() -> service.cancelDispatched(other.getId(), "Wrong branch"))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(other.getStatus()).isEqualTo(status);
        }
        verify(shipmentService, never()).undoDispatch(any(), any(), any());
    }

    @Test
    @DisplayName("cancelDispatched is for the Company Admin only")
    void cancelDispatchedIsAdminOnly() throws Exception {
        String rule = ManifestServiceImpl.class.getMethod("cancelDispatched", UUID.class, String.class)
                .getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value();
        assertThat(rule).isEqualTo("hasRole('" + Roles.COMPANY_ADMIN + "')");
    }

    @Test
    @DisplayName("dispatch refuses a manifest with no shipment")
    void dispatchRefusesWithoutShipments() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of());

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no shipment");
        verify(vehicleService, never()).getById(any());
    }

    @Test
    @DisplayName("dispatch refuses an inactive vehicle")
    void dispatchRefusesInactiveVehicle() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId()))
                .thenReturn(List.of(mock(Shipment.class)));
        Vehicle inactive = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.INACTIVE)
                .active(false).build();
        when(vehicleService.getById(vehicleId)).thenReturn(inactive);

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), vehicleId, UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not active");
    }

    @Test
    @DisplayName("dispatch assigns vehicle+driver, moves the manifest to DISPATCHED, and transitions its MANIFEST_CREATED shipments")
    void dispatchHappyPath() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);

        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(dispatched.getVehicleId()).isEqualTo(vehicleId);
        assertThat(dispatched.getDriverUserId()).isEqualTo(driverId);
        verify(shipmentService).transitionToDispatched(
                List.of(ready.getId()), manifest.getId(), vehicleId, manifest.getBookingBranchId());
        verify(shipmentService, never()).markPickedUpForDirectDelivery(any());

        var activity = com.courier.shared.activity.application.ActivityContext.get();
        assertThat(activity).isNotNull();
        assertThat(activity.oldValue()).containsEntry("status", "CREATED");
        assertThat(activity.newValue()).containsEntry("status", "DISPATCHED");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("dispatch on a DIRECT_COMPANY_DELIVERY manifest also marks its shipments picked up directly")
    void dispatchOnDirectDeliveryMarksPickedUp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED, DeliveryMode.DIRECT_COMPANY_DELIVERY, null);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);

        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        verify(shipmentService).markPickedUpForDirectDelivery(List.of(ready.getId()));
    }

    @Test
    @DisplayName("dispatch succeeds with no OTP ever requested — OTP is optional for now")
    void dispatchSucceedsWithoutAnyOtp() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId()))
                .thenReturn(List.of(mock(Shipment.class)));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    @DisplayName("verifyDispatchOtp registers a wrong code as a failed attempt")
    void verifyDispatchOtpRejectsWrongCode() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID driverId = UUID.randomUUID();
        manifest.issueDispatchOtp(driverId, "hashed", java.time.Instant.now().plusSeconds(300));
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(passwordEncoder.matches("000000", "hashed")).thenReturn(false);

        assertThatThrownBy(() -> service.verifyDispatchOtp(manifest.getId(), driverId, "000000"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Incorrect OTP");
        assertThat(manifest.getDispatchOtpAttempts()).isEqualTo(1);
    }

    @Test
    @DisplayName("dispatch refuses a manifest that has already been dispatched")
    void dispatchRefusedTwice() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));

        assertThatThrownBy(() -> service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(), null, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been dispatched");
        verify(shipmentService, never()).findManifestCreatedShipments(any());
    }

    @Test
    @DisplayName("hub Create & Dispatch: a hub manifest dispatches with zero out-scans (2027-01-02)")
    void dispatchesHubManifestWithZeroOutScans() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID shipmentId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(shipmentId);
        when(ready.getNumberOfPackages()).thenReturn(3);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(manifestRepository.save(any(Manifest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        branchIs(BOOKING_BRANCH, "HUB");
        when(hubOutScanRecord.countScanned(COMPANY, manifest.getId())).thenReturn(0);
        vehicleActive(true);

        Manifest dispatched = dispatchIt(manifest);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        verify(shipmentService).transitionToDispatched(List.of(shipmentId), manifest.getId(), VEHICLE, BOOKING_BRANCH);
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("dispatch succeeds on a hub-originated manifest (out-scans no longer needed)")
    void dispatchSucceedsHubManifestWhenFullyOutScanned() {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        UUID vehicleId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(UUID.randomUUID());
        when(ready.getStatus()).thenReturn(ShipmentStatus.MANIFEST_CREATED);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY))
                .thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(branchDirectory.findBranch(BOOKING_BRANCH, COMPANY)).thenReturn(Optional.of(
                new com.courier.modules.manifest.domain.BranchDirectoryPort.BranchRef(
                        BOOKING_BRANCH, COMPANY, "HUB", true)));
        Vehicle active = Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build();
        when(vehicleService.getById(vehicleId)).thenReturn(active);
        when(userService.getById(driverId)).thenReturn(mock(User.class));

        Manifest dispatched = service.dispatch(manifest.getId(), vehicleId, driverId, null, null, null, null, null);

        assertThat(dispatched.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    private Manifest dispatchReady(UUID shipmentId) {
        Manifest manifest = existingManifest(ManifestStatus.CREATED);
        Shipment ready = mock(Shipment.class);
        when(ready.getId()).thenReturn(shipmentId);
        when(manifestRepository.findByIdWithinCompany(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.findManifestCreatedShipments(manifest.getId())).thenReturn(List.of(ready));
        when(vehicleService.getById(any())).thenReturn(
                Vehicle.builder().vehicleNumber("MH12AB1234").status(VehicleStatus.AVAILABLE).build());
        Manifest dispatched = service.dispatch(manifest.getId(), UUID.randomUUID(), UUID.randomUUID(),
                null, null, null, null, null);
        com.courier.shared.activity.application.ActivityContext.clear();
        return dispatched;
    }

    @Test
    @DisplayName("dispatch tells the E-Way Bill side the vehicle and the branch it leaves from")
    void dispatchPassesBranchPlace() {
        UUID shipmentId = UUID.randomUUID();

        dispatchReady(shipmentId);

        verify(ewayBillService).triggerPartBForShipments(List.of(shipmentId),
                new com.courier.modules.ewaybill.application.EwayBillService.DispatchDetails(
                        "MH12AB1234", "ROAD", BOOKING_BRANCH));
    }

    @Test
    @DisplayName("a failing E-Way Bill side never stops a dispatch")
    void dispatchSurvivesEwayBillFailure() {
        org.mockito.Mockito.doThrow(new RuntimeException("boom"))
                .when(ewayBillService).triggerPartBForShipments(any(), any());

        assertThat(dispatchReady(UUID.randomUUID()).getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    @DisplayName("a dispatched manifest with nothing left to receive is completed")
    void completeIfReceivedCompletes() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdForUpdate(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.hasShipmentInTransitOn(manifest.getId())).thenReturn(false);
        java.time.Instant at = java.time.Instant.parse("2026-12-21T05:00:00Z");

        service.completeIfReceived(manifest.getId(), at);

        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.COMPLETED);
        assertThat(manifest.getCompletedAt()).isEqualTo(at);
        verify(manifestRepository).save(manifest);
    }

    @Test
    @DisplayName("a manifest received short stays dispatched")
    void completeIfReceivedKeepsShortManifestOpen() {
        Manifest manifest = existingManifest(ManifestStatus.DISPATCHED);
        when(manifestRepository.findByIdForUpdate(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));
        when(shipmentService.hasShipmentInTransitOn(manifest.getId())).thenReturn(true);

        service.completeIfReceived(manifest.getId(), java.time.Instant.now());

        assertThat(manifest.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        verify(manifestRepository, never()).save(any());
    }

    @Test
    @DisplayName("completing is a no-op for a manifest that is not on the road")
    void completeIfReceivedIgnoresOtherStatuses() {
        for (ManifestStatus status : List.of(ManifestStatus.CREATED, ManifestStatus.COMPLETED, ManifestStatus.CANCELLED)) {
            Manifest manifest = existingManifest(status);
            when(manifestRepository.findByIdForUpdate(manifest.getId(), COMPANY)).thenReturn(Optional.of(manifest));

            service.completeIfReceived(manifest.getId(), java.time.Instant.now());

            assertThat(manifest.getStatus()).isEqualTo(status);
        }
        verify(manifestRepository, never()).save(any());
    }

    private Manifest existingManifest(ManifestStatus status) {
        return existingManifest(status, DeliveryMode.BRANCH_DELIVERY, DELIVERY_BRANCH);
    }

    private Manifest existingManifest(ManifestStatus status, DeliveryMode deliveryMode, UUID deliveryBranchId) {
        Manifest manifest = Manifest.builder()
                .manifestNumber("MFT-250101-1234")
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(deliveryBranchId)
                .deliveryMode(deliveryMode)
                .status(status)
                .build();
        manifest.setCompanyId(COMPANY);
        return manifest;
    }

    // ------------------------------------------------------------- E-Way Bill warnings

    private static com.courier.modules.ewaybill.application.EwayBillService.EwayBillSnapshot ewayBill(
            String number, String status, java.time.Instant validUntil, boolean test) {
        return new com.courier.modules.ewaybill.application.EwayBillService.EwayBillSnapshot(UUID.randomUUID(), number,
                status, "INV", null, null, validUntil, null, null, test, null);
    }

    private List<com.courier.modules.manifest.application.ManifestService.EwayBillWarning> warningsFor(
            boolean required, com.courier.modules.ewaybill.application.EwayBillService.EwayBillSnapshot bill) {
        UUID id = UUID.randomUUID();
        Manifest m = openManifest(id);
        Shipment s = shipmentService.findManifestCreatedShipments(m.getId()).get(0);
        s.setShipmentNumber("AMB-1");
        s.setEwayBillRequired(required);
        when(ewayBillService.findLatestForShipments(any()))
                .thenReturn(bill == null ? java.util.Map.of() : java.util.Map.of(id, bill));
        return service.ewayBillWarnings(m.getId());
    }

    @Test
    void warnsForRequiredBillWithoutNumber() {
        assertThat(warningsFor(true, null)).singleElement().satisfies(w -> {
            assertThat(w.shipmentNumber()).isEqualTo("AMB-1");
            assertThat(w.reason()).isEqualTo("No E-Way Bill number");
        });
        assertThat(warningsFor(true, ewayBill(null, "FAILED", null, false))).hasSize(1);
        assertThat(warningsFor(true, ewayBill("123456789012", "CANCELLED", null, false))).singleElement()
                .satisfies(w -> assertThat(w.reason()).isEqualTo("E-Way Bill is cancelled"));
    }

    @Test
    void warnsForExpiredBill() {
        assertThat(warningsFor(true, ewayBill("123456789012", "GENERATED", java.time.Instant.now().minusSeconds(5),
                false))).singleElement().satisfies(w -> assertThat(w.reason()).isEqualTo("E-Way Bill has expired"));
        assertThat(warningsFor(true, ewayBill("123456789012", "EXPIRED", null, false))).hasSize(1);
    }

    @Test
    void warnsForTestBill() {
        assertThat(warningsFor(true, ewayBill("TEST 123456789012", "GENERATED", null, true))).singleElement()
                .satisfies(w -> assertThat(w.reason()).isEqualTo("Only a test E-Way Bill"));
    }

    @Test
    void noWarningWhenNotRequired() {
        assertThat(warningsFor(false, null)).isEmpty();
    }

    @Test
    void noWarningWithNumber() {
        assertThat(warningsFor(true, ewayBill("123456789012", "PART_A_GENERATED", null, false))).isEmpty();
        assertThat(warningsFor(true, ewayBill("123456789012", "GENERATED", java.time.Instant.now().plusSeconds(60),
                false))).isEmpty();
    }
}
