package com.courier.modules.shipment.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The shipment half of "Pickup to my hub": only the hub's own parcels still at the customer go on. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PickupManifestAttachTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID OTHER_HUB = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private com.courier.shared.audit.application.AuditService auditService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private CustomerService customerService;

    @InjectMocks private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser user = new AuthenticatedUser(
                UUID.randomUUID(), COMPANY, "admin@test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void attachToPickupManifest_awaitingOwnParcel_attached() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, HUB, ShipmentStatus.BOOKED, null);

        Shipment attached = service.attachToPickupManifest(shipment.getId(), MANIFEST, HUB, "MF-0001");

        assertThat(attached.getManifestId()).isEqualTo(MANIFEST);
        assertThat(attached.getNextLocationId()).isEqualTo(HUB);
        assertThat(attached.getRoutedByManifestId()).isEqualTo(MANIFEST);
        assertThat(attached.getDeliveryBranchId()).isNull();
        assertThat(attached.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(attached.isAwaitingPickup()).isTrue();
        ArgumentCaptor<ShipmentStatusHistory> history = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(history.capture());
        assertThat(history.getValue().getRemarks()).isEqualTo("Picked up from customer — manifest MF-0001");
        assertThat(history.getValue().getManifestId()).isEqualTo(MANIFEST);
    }

    @Test
    void attachToPickupManifest_notAwaiting_rejected() {
        Shipment atHub = parcel(BookedAt.HUB, HUB, ShipmentStatus.BOOKED, null);
        Shipment received = parcel(BookedAt.CUSTOMER, HUB, ShipmentStatus.BOOKED, null);
        received.markPickupReceived(Instant.now());

        assertThatThrownBy(() -> service.attachToPickupManifest(atHub.getId(), MANIFEST, HUB, "MF-0001"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Shipment HUB1-000001 is not waiting at the customer.");
        assertThatThrownBy(() -> service.attachToPickupManifest(received.getId(), MANIFEST, HUB, "MF-0001"))
                .hasMessage("Shipment HUB1-000001 is not waiting at the customer.");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void attachToPickupManifest_otherHubsParcel_rejected() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, OTHER_HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.attachToPickupManifest(shipment.getId(), MANIFEST, HUB, "MF-0001"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Shipment HUB1-000001 was booked at another hub.");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void attachToPickupManifest_alreadyOnManifest_rejected() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, HUB, ShipmentStatus.BOOKED, UUID.randomUUID());

        assertThatThrownBy(() -> service.attachToPickupManifest(shipment.getId(), MANIFEST, HUB, "MF-0001"))
                .hasMessage("Shipment HUB1-000001 is already on a manifest.");
    }

    @Test
    void attachToPickupManifest_notBooked_rejected() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, HUB, ShipmentStatus.CANCELLED, null);

        assertThatThrownBy(() -> service.attachToPickupManifest(shipment.getId(), MANIFEST, HUB, "MF-0001"))
                .hasMessage("Shipment HUB1-000001 is CANCELLED — only a booked parcel can be picked up.");
    }

    @Test
    void customerName_businessCustomerElseSender() {
        UUID customerId = UUID.randomUUID();
        Customer customer = mock(Customer.class);
        when(customer.displayName()).thenReturn("Acme Traders");
        when(customerService.getById(customerId)).thenReturn(customer);
        Shipment tbb = Shipment.builder().businessCustomerId(customerId).senderName("Ravi").build();
        Shipment walkIn = Shipment.builder().senderName("Asha Shah").build();

        assertThat(service.customerName(tbb)).isEqualTo("Acme Traders");
        assertThat(service.customerName(walkIn)).isEqualTo("Asha Shah");
    }

    @Test
    void transitionToDispatched_withoutVehicle_noWalletSideEffects() {
        Shipment shipment = parcel(BookedAt.CUSTOMER, HUB, ShipmentStatus.MANIFEST_CREATED, MANIFEST);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));

        List<Shipment> dispatched = service.transitionToDispatched(List.of(shipment.getId()), MANIFEST, null, HUB);

        assertThat(dispatched).singleElement()
                .extracting(Shipment::getStatus).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(shipment.getBookingCommissionCreditedAt()).isNull();
        // Only the notification event — no commission or wallet event for a pickup leg.
        verify(eventPublisher).publishEvent(any(com.courier.modules.shipment.application.event.ShipmentEvent.Dispatched.class));
        verify(eventPublisher, never()).publishEvent(
                any(com.courier.modules.shipment.application.event.ShipmentEvent.InScanCommissionEarned.class));
    }

    private Shipment parcel(BookedAt bookedAt, UUID bookingBranch, ShipmentStatus status, UUID manifestId) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("HUB1-000001").trackingNumber("12345678901")
                .bookingBranchId(bookingBranch).currentLocationId(bookingBranch)
                .status(status).bookedAt(bookedAt).manifestId(manifestId)
                .build();
        shipment.setCompanyId(COMPANY);
        shipment.setId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }
}
