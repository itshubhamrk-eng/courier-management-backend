package com.courier.modules.manifest.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.domain.BranchDirectoryPort;
import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.manifest.domain.Vehicle;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** "Pickup to my hub": a hub's own customer-booked parcels, customer to that hub, dispatched on creation. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PickupToHubManifestTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID OTHER_HUB = UUID.randomUUID();
    private static final UUID S1 = UUID.randomUUID();
    private static final UUID S2 = UUID.randomUUID();
    private static final UUID S3 = UUID.randomUUID();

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
    @Mock private BranchDirectoryPort branchDirectory;
    @Mock private com.courier.modules.manifest.domain.HubOutScanCheckPort hubOutScanCheck;
    @Mock private com.courier.modules.manifest.domain.HubOutScanRecordPort hubOutScanRecord;

    private ManifestServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ManifestServiceImpl(manifestRepository, shipmentService, vehicleService,
                userService, auditService, ewayBillService, companySettingsService,
                communicationSettingService, smsProvider, passwordEncoder, objectMapper,
                branchDirectory, hubOutScanCheck, hubOutScanRecord);
        CompanyContext.setCompanyId(COMPANY);
        actAs(Roles.COMPANY_ADMIN);
        when(manifestRepository.save(any(Manifest.class))).thenAnswer(inv -> inv.getArgument(0));
        branchIs(HUB, "HUB");
        branchIs(OTHER_HUB, "HUB");
        when(shipmentService.attachToPickupManifest(any(), any(), any(), any()))
                .thenAnswer(inv -> Shipment.builder().numberOfPackages(1).build());
        when(shipmentService.customerName(any())).thenReturn("Acme Traders", "Asha Shah", "Acme Traders");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void create_pickupToHub_sameHubBothEnds_createdAndDispatched() {
        Manifest created = service.create(pickup(HUB, HUB, List.of(S1, S2, S3)));

        assertThat(created.isPickupToHub()).isTrue();
        assertThat(created.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
        assertThat(created.getDispatchedAt()).isNotNull();
        assertThat(created.getDeliveryMode()).isEqualTo(DeliveryMode.BRANCH_DELIVERY);
        assertThat(created.getFlowType()).isEqualTo(FlowType.STANDARD);
        assertThat(created.getPickupFromName()).isEqualTo("Acme Traders, Asha Shah");
        assertThat(created.getVehicleId()).isNull();
        verify(shipmentService).requireFlowType(List.of(S1, S2, S3), FlowType.STANDARD);
        verify(shipmentService).attachToPickupManifest(eq(S1), eq(created.getId()), eq(HUB), anyString());
        verify(shipmentService).attachToPickupManifest(eq(S2), eq(created.getId()), eq(HUB), anyString());
        verify(shipmentService).attachToPickupManifest(eq(S3), eq(created.getId()), eq(HUB), anyString());
        verify(shipmentService, never()).attachToManifest(any(), any(), any(), any(), any());
        verify(shipmentService, never()).attachToManifest(any(), any(), any(), any(), any(), anyBoolean());
        verify(shipmentService).transitionToDispatched(List.of(S1, S2, S3), created.getId(), null, HUB);
        verify(shipmentService, never()).markPickedUpForDirectDelivery(any());
        verify(hubOutScanCheck, never()).allScanned(any(), any(), any());
        verify(hubOutScanRecord, never()).record(any(), any(), any(), any(), any());
        verify(vehicleService, never()).getById(any());
    }

    @Test
    void create_pickupToHub_withVehicleAndDriver_savesThem() {
        UUID vehicleId = UUID.randomUUID();
        Vehicle vehicle = mock(Vehicle.class);
        when(vehicle.isActive()).thenReturn(true);
        when(vehicleService.getById(vehicleId)).thenReturn(vehicle);

        Manifest created = service.create(new CreateManifestCommand(HUB, HUB, DeliveryMode.BRANCH_DELIVERY, null,
                List.of(S1), null, false, FlowType.STANDARD, " Ravi ", "9876500000", vehicleId, null, null, true));

        assertThat(created.getVehicleId()).isEqualTo(vehicleId);
        assertThat(created.getDriverName()).isEqualTo("Ravi");
        assertThat(created.getDriverMobile()).isEqualTo("9876500000");
        verify(shipmentService).transitionToDispatched(List.of(S1), created.getId(), vehicleId, HUB);
    }

    @Test
    void create_pickupToHub_inactiveVehicle_rejected() {
        UUID vehicleId = UUID.randomUUID();
        Vehicle vehicle = mock(Vehicle.class);
        when(vehicle.isActive()).thenReturn(false);
        when(vehicle.getVehicleNumber()).thenReturn("MH12AB1234");
        when(vehicleService.getById(vehicleId)).thenReturn(vehicle);

        assertThatThrownBy(() -> service.create(new CreateManifestCommand(HUB, HUB, DeliveryMode.BRANCH_DELIVERY,
                null, List.of(S1), null, false, FlowType.STANDARD, null, null, vehicleId, null, null, true)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Vehicle MH12AB1234 is not active.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    void create_pickupToHub_branchNotHub_rejected() {
        branchIs(HUB, "BRANCH");

        assertThatThrownBy(() -> service.create(pickup(HUB, HUB, List.of(S1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Pickup to my hub needs a hub.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    void create_pickupToHub_differentEnds_rejected() {
        assertThatThrownBy(() -> service.create(pickup(HUB, OTHER_HUB, List.of(S1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A pickup manifest goes from a hub to the same hub.");
        assertThatThrownBy(() -> service.create(pickup(HUB, null, List.of(S1))))
                .hasMessage("A pickup manifest goes from a hub to the same hub.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    void create_pickupToHub_msrtc_rejected() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(HUB, HUB, DeliveryMode.BRANCH_DELIVERY,
                null, List.of(S1), null, false, FlowType.MSRTC, null, null, null, null, null, true)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A pickup manifest is for standard parcels only.");
        verify(manifestRepository, never()).save(any());
    }

    @Test
    void create_pickupToHub_callerOfOtherHub_rejected() {
        actAs(Roles.OPERATOR);
        callerBranch(OTHER_HUB);

        assertThatThrownBy(() -> service.create(pickup(HUB, HUB, List.of(S1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You can only make a pickup manifest for your own hub.");
        verify(manifestRepository, never()).save(any());
        verify(shipmentService, never()).attachToPickupManifest(any(), any(), any(), any());
    }

    @Test
    void create_pickupToHub_callerWithoutBranch_rejected() {
        actAs(Roles.HUB_MANAGER);
        callerBranch(null);

        assertThatThrownBy(() -> service.create(pickup(HUB, HUB, List.of(S1))))
                .hasMessage("You can only make a pickup manifest for your own hub.");
    }

    @Test
    void create_pickupToHub_callerWithHubIdOnly_allowed() {
        actAs(Roles.HUB_MANAGER);
        User me = mock(User.class);
        when(me.getHubId()).thenReturn(HUB);
        when(userService.getCurrent()).thenReturn(me);

        Manifest created = service.create(pickup(HUB, HUB, List.of(S1)));

        assertThat(created.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    void create_pickupToHub_callerOfSameHub_allowed() {
        actAs(Roles.OPERATOR);
        callerBranch(HUB);

        Manifest created = service.create(pickup(HUB, HUB, List.of(S1)));

        assertThat(created.getStatus()).isEqualTo(ManifestStatus.DISPATCHED);
    }

    @Test
    void create_pickupToHub_fromNameCutTo500() {
        when(shipmentService.customerName(any())).thenReturn("A".repeat(300), "B".repeat(300));

        Manifest created = service.create(pickup(HUB, HUB, List.of(S1, S2)));

        assertThat(created.getPickupFromName()).hasSize(500).startsWith("A".repeat(300) + ", B");
    }

    @Test
    void create_normal_sameBranchBothEnds_stillRejected() {
        assertThatThrownBy(() -> service.create(new CreateManifestCommand(HUB, HUB, DeliveryMode.BRANCH_DELIVERY,
                null, List.of(S1), null, false, FlowType.MSRTC)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The delivery branch must be a different branch from the booking branch.");
        verify(shipmentService, never()).attachToPickupManifest(any(), any(), any(), any());
    }

    @Test
    void create_normal_isNotPickup() {
        UUID delivery = UUID.randomUUID();

        Manifest created = service.create(new CreateManifestCommand(HUB, delivery, DeliveryMode.BRANCH_DELIVERY,
                "Pune", List.of(S1), null));

        assertThat(created.isPickupToHub()).isFalse();
        assertThat(created.getPickupFromName()).isNull();
        assertThat(created.getStatus()).isEqualTo(ManifestStatus.CREATED);
        verify(shipmentService, never()).attachToPickupManifest(any(), any(), any(), any());
        verify(shipmentService, never()).transitionToDispatched(any(), any(), any(), any());
    }

    @Test
    void dispatchPickup_onNormalManifest_refused() {
        Manifest manifest = Manifest.builder().manifestNumber("M-1").build();

        assertThatThrownBy(() -> manifest.dispatchPickup(java.time.Instant.now()))
                .isInstanceOf(BusinessRuleException.class);
    }

    private static CreateManifestCommand pickup(UUID booking, UUID delivery, List<UUID> ids) {
        return new CreateManifestCommand(booking, delivery, DeliveryMode.BRANCH_DELIVERY, null, ids, null,
                false, FlowType.STANDARD, null, null, null, null, null, true);
    }

    private void branchIs(UUID id, String type) {
        when(branchDirectory.findBranch(id, COMPANY)).thenReturn(Optional.of(
                new BranchDirectoryPort.BranchRef(id, COMPANY, type, true)));
    }

    private void actAs(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "ops@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private void callerBranch(UUID branchId) {
        User me = mock(User.class);
        when(me.getBranchId()).thenReturn(branchId);
        when(userService.getCurrent()).thenReturn(me);
    }
}
