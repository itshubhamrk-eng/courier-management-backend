package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.User;
import com.courier.modules.crossing.application.CrossingService;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.CompanyDrsSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.company.application.UserService;
import com.courier.modules.support.application.TicketCategoryService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The hub receives its own pickup parcels by package-label scan only; then DRS and removal rules. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PickupReceiveTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();
    private static final String AWB = "12345678901";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private com.courier.shared.audit.application.AuditService auditService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private BranchService branchService;
    @Mock private CrossingService crossingService;
    @Mock private TicketCategoryService ticketCategoryService;
    @Mock private DeliveryAssignmentRepository deliveryAssignmentRepository;
    @Mock private CompanyDrsSequenceRepository companyDrsSequenceRepository;
    @Mock private UserService userService;
    @Mock private com.courier.modules.shipment.domain.DeliveryAttemptRepository deliveryAttemptRepository;

    @InjectMocks private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        signIn(Roles.COMPANY_ADMIN);
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        Branch hub = mock(Branch.class);
        when(hub.getBranchName()).thenReturn("Pune Hub");
        when(branchService.getById(HUB)).thenReturn(hub);
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ receive

    @Test
    void scan_pickupParcel_allPackagesScanned_readyForManifestAtHub() {
        Shipment shipment = onPickupManifest(2);

        var result = service.inScan(HUB, List.of(AWB), "MF-0001", null, null, null,
                List.of(AWB + "-001", AWB + "-002"));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getCurrentLocationId()).isEqualTo(HUB);
        assertThat(shipment.getPickupReceivedAt()).isNotNull();
        assertThat(shipment.isAwaitingPickup()).isFalse();
        assertThat(shipment.getManifestId()).isNull();
        assertThat(shipment.getNextLocationId()).isNull();
        assertThat(shipment.getDeliveryBranchId()).isNull();
        ArgumentCaptor<ShipmentStatusHistory> history = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(history.capture());
        assertThat(history.getValue().getRemarks()).isEqualTo("Received at Pune Hub");
        assertThat(history.getValue().getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        // The manifest completes through the usual InScanned listener.
        ArgumentCaptor<ShipmentEvent.InScanned> scanned = ArgumentCaptor.forClass(ShipmentEvent.InScanned.class);
        verify(eventPublisher).publishEvent(scanned.capture());
        assertThat(scanned.getValue().manifestId()).isEqualTo(MANIFEST);
        // No crossing hop is touched and no booking commission is earned by the hub's own receive.
        verify(crossingService, never()).arriveAt(any(), any());
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    @Test
    void inScan_withoutPackageScans_pickupParcel_refused() {
        Shipment shipment = onPickupManifest(1);

        var result = service.inScan(HUB, List.of(AWB), "MF-0001", null, null, null, null);

        assertThat(result.successCount()).isZero();
        assertThat(result.results()).singleElement().satisfies(o -> {
            assertThat(o.success()).isFalse();
            assertThat(o.message()).isEqualTo(
                    "Scan every package label of " + AWB + " — pickup parcels cannot be ticked.");
        });
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(shipment.getPickupReceivedAt()).isNull();
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void inScan_withoutPackageScans_awaitingParcelOnNoManifest_refusedForItsStatus() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, null);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, AWB)).thenReturn(Optional.of(shipment));

        var result = service.inScan(HUB, List.of(AWB), null, null, null, null, null);

        assertThat(result.results()).singleElement().satisfies(o -> {
            assertThat(o.success()).isFalse();
            assertThat(o.message()).isEqualTo("Cannot be received — currently BOOKED.");
        });
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void inScan_packageIdTypedAsTrackingNumber_pickupParcel_refused() {
        // A label id in trackingNumbers misses the exact-AWB lookup; it must not slip past the tally.
        Shipment shipment = onPickupManifest(2);

        var result = service.inScan(HUB, List.of(AWB + "-001"), "MF-0001", null, null, null,
                List.of(AWB + "-001"));

        assertThat(result.successCount()).isZero();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void inScan_packagesShort_pickupParcel_staysDispatchedAndShort() {
        Shipment shipment = onPickupManifest(3);

        var result = service.inScan(HUB, List.of(AWB), "MF-0001", null, null, null,
                List.of(AWB + "-001", AWB + "-002"));

        assertThat(result.results()).isEmpty();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(shipment.getPickupReceivedAt()).isNull();
        ArgumentCaptor<ShipmentEvent.ShortageReported> shortage =
                ArgumentCaptor.forClass(ShipmentEvent.ShortageReported.class);
        verify(eventPublisher).publishEvent(shortage.capture());
        assertThat(shortage.getValue().entries()).singleElement().satisfies(e -> {
            assertThat(e.trackingNumber()).isEqualTo(AWB);
            assertThat(e.packagesScanned()).isEqualTo(2);
            assertThat(e.packagesTotal()).isEqualTo(3);
        });
    }

    // ------------------------------------------------------------------ DRS

    @Test
    void drs_receivedCustomerParcelAtOwnBookingHub_allowed() {
        signInAtHub();
        Shipment shipment = received(ShipmentStatus.READY_FOR_MANIFEST);

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    void drs_awaitingParcel_refused() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, null);

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(result.results().get(0).message()).isEqualTo("Cannot be assigned — currently BOOKED.");
    }

    @Test
    void drs_hubBookedParcelStillAtBookingHub_allowedAndRunBelongsToHub() {
        for (ShipmentStatus status : List.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST)) {
            signInAtHub();
            bookingBranchIs(BranchType.HUB);
            Shipment shipment = parcel(BookedAt.HUB, status, null);

            var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

            assertThat(result.successCount()).isEqualTo(1);
            assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
        }
        ArgumentCaptor<DeliveryAssignment> saved = ArgumentCaptor.forClass(DeliveryAssignment.class);
        verify(deliveryAssignmentRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(a -> assertThat(a.getDeliveryBranchId()).isEqualTo(HUB));
    }

    @Test
    void drs_bookedParcel_refusedAtCpOnManifestOrForADeliveryBranch() {
        bookingBranchIs(BranchType.CP);
        assertDrsRefused(parcel(BookedAt.HUB, ShipmentStatus.BOOKED, null));

        bookingBranchIs(BranchType.HUB);
        assertDrsRefused(parcel(BookedAt.HUB, ShipmentStatus.MANIFEST_CREATED, MANIFEST));
        Shipment addressed = parcel(BookedAt.HUB, ShipmentStatus.BOOKED, null);
        addressed.setDeliveryBranchId(UUID.randomUUID());
        assertDrsRefused(addressed);
    }

    @Test
    void failedDelivery_hubBookedParcel_backToReadyForManifest_directDeliveryToInScan() {
        assertThat(statusAfterFailedRunFrom(ShipmentStatus.BOOKED)).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(statusAfterFailedRunFrom(ShipmentStatus.IN_SCAN)).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    private ShipmentStatus statusAfterFailedRunFrom(ShipmentStatus before) {
        Shipment shipment = parcel(BookedAt.HUB, ShipmentStatus.OUT_FOR_DELIVERY, null);
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(List.of(
                ShipmentStatusHistory.builder().status(ShipmentStatus.OUT_FOR_DELIVERY).previousStatus(before).build()));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(DeliveryAssignment.builder().build()));
        when(deliveryAttemptRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        service.recordFailedDelivery(shipment.getId(), new ShipmentService.FailedDeliveryCommand(
                com.courier.modules.shipment.domain.DeliveryFailureReason.values()[0], "closed"));
        return shipment.getStatus();
    }

    private void assertDrsRefused(Shipment shipment) {
        ShipmentStatus before = shipment.getStatus();
        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);
        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(before);
    }

    private void bookingBranchIs(BranchType type) {
        when(branchService.getById(HUB)).thenReturn(Branch.builder().branchName("Hub").branchType(type).build());
    }

    // ------------------------------------------------------------------ what a manifest carried

    @Test
    void carriedByManifest_countsReceivedParcelsOnce() {
        UUID other = UUID.randomUUID();
        Shipment stillOn = parcel(BookedAt.HUB, ShipmentStatus.DISPATCHED, MANIFEST);
        Shipment received = parcel(BookedAt.HUB, ShipmentStatus.READY_FOR_MANIFEST, null);
        when(shipmentRepository.findAllByCompanyIdAndManifestIdIn(any(), any())).thenReturn(List.of(stillOn));
        when(historyRepository.findShipmentsInStatusOnManifests(any(), any(), any())).thenReturn(List.of(
                new Object[] {MANIFEST, stillOn.getId()}, new Object[] {MANIFEST, received.getId()},
                new Object[] {other, received.getId()}));
        when(shipmentRepository.findAllByCompanyIdAndIdIn(any(), any())).thenReturn(List.of(received));

        var carried = service.findCarriedByManifestIds(List.of(MANIFEST, other));

        assertThat(carried.get(MANIFEST)).containsExactlyInAnyOrder(stillOn, received);
        assertThat(carried.get(other)).containsExactly(received);
    }

    @Test
    void failedDelivery_receivedCustomerParcel_backToReadyForManifestAtHub() {
        Shipment shipment = received(ShipmentStatus.OUT_FOR_DELIVERY);
        DeliveryAssignment assignment = DeliveryAssignment.builder().build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAttemptRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        service.recordFailedDelivery(shipment.getId(), new ShipmentService.FailedDeliveryCommand(
                com.courier.modules.shipment.domain.DeliveryFailureReason.values()[0], "closed"));

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    // ------------------------------------------------------------------ remove from manifest

    @Test
    void detach_receivedCustomerParcel_revertsToReadyForManifest() {
        UUID vendorManifest = UUID.randomUUID();
        Shipment shipment = received(ShipmentStatus.MANIFEST_CREATED);
        shipment.setManifestId(vendorManifest);

        Shipment detached = service.detachFromManifest(shipment.getId(), vendorManifest);

        assertThat(detached.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(detached.getManifestId()).isNull();
    }

    @Test
    void detach_hubBookedParcel_stillRevertsToBooked() {
        Shipment shipment = parcel(BookedAt.HUB, ShipmentStatus.MANIFEST_CREATED, MANIFEST);

        Shipment detached = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(detached.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    // ------------------------------------------------------------------ helpers

    /** Attached to a dispatched "Pickup to my hub" manifest, as Task 3 leaves it. */
    private Shipment onPickupManifest(int packages) {
        Shipment shipment = parcel(BookedAt.CUSTOMER, ShipmentStatus.DISPATCHED, MANIFEST);
        shipment.setNextLocationId(HUB);
        shipment.setRoutedByManifestId(MANIFEST);
        shipment.setNumberOfPackages(packages);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, AWB)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    /** A Customer parcel already received at its booking hub. */
    private Shipment received(ShipmentStatus status) {
        Shipment shipment = parcel(BookedAt.CUSTOMER, status, null);
        shipment.markPickupReceived(Instant.now());
        return shipment;
    }

    private Shipment parcel(BookedAt bookedAt, ShipmentStatus status, UUID manifestId) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("HUB1-000001").trackingNumber(AWB)
                .bookingBranchId(HUB).currentLocationId(HUB)
                .status(status).bookedAt(bookedAt).manifestId(manifestId)
                .build();
        shipment.setCompanyId(COMPANY);
        shipment.setId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private void signInAtHub() {
        signIn(Roles.HUB_MANAGER);
        User me = mock(User.class);
        when(me.getBranchId()).thenReturn(HUB);
        when(userService.getCurrent()).thenReturn(me);
    }
}
