package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentSpecifications;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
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

/** A parcel still at the customer stays off normal manifests until the hub has received it. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AwaitingPickupManifestBlockTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID DESTINATION = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();
    private static final String MESSAGE =
            "Shipment HUB1-000001 is still at the customer — receive it at the hub first.";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository historyRepository;
    @Mock private com.courier.shared.audit.application.AuditService auditService;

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
    void attach_awaitingParcel_hubTransfer_rejected() {
        Shipment shipment = customerParcel(null);

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, HUB, DESTINATION, null, true))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(MESSAGE);
        assertThat(shipment.getManifestId()).isNull();
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void attach_awaitingParcel_branch_rejected() {
        Shipment shipment = customerParcel(null);

        assertThatThrownBy(() -> service.attachToManifest(shipment.getId(), MANIFEST, HUB, DESTINATION, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(MESSAGE);
        assertThat(shipment.getDeliveryBranchId()).isNull();
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void attach_customerParcelReceived_allowed() {
        Shipment shipment = customerParcel(Instant.now());
        shipment.setStatus(ShipmentStatus.READY_FOR_MANIFEST);

        Shipment attached = service.attachToManifest(shipment.getId(), MANIFEST, HUB, DESTINATION, null);

        assertThat(attached.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(attached.getManifestId()).isEqualTo(MANIFEST);
    }

    @Test
    void search_awaitingPickupTrue_onlyAwaiting() {
        Criteria c = new Criteria();

        ShipmentSpecifications.matching(ShipmentCriteria.none().withAwaitingPickup(true))
                .toPredicate(c.root, c.query, c.cb);

        verify(c.cb).and(new Predicate[]{c.awaiting});
        verify(c.cb, never()).not(any());
    }

    @Test
    void search_awaitingPickupFalse_excludesAwaiting() {
        Criteria c = new Criteria();

        ShipmentSpecifications.matching(ShipmentCriteria.none().withAwaitingPickup(false))
                .toPredicate(c.root, c.query, c.cb);

        verify(c.cb).and(new Predicate[]{c.notAwaiting});
    }

    @Test
    void search_withoutAwaitingPickup_doesNotFilter() {
        Criteria c = new Criteria();

        ShipmentSpecifications.matching(ShipmentCriteria.none()).toPredicate(c.root, c.query, c.cb);

        verify(c.root, never()).get("bookedAt");
        verify(c.cb).conjunction();
    }

    @Test
    void awaitingPickup_survivesNarrowingCopies() {
        ShipmentCriteria criteria = ShipmentCriteria.none().withAwaitingPickup(false);

        assertThat(criteria.withoutLegacy().awaitingPickup()).isFalse();
        assertThat(criteria.withRateNotSet().awaitingPickup()).isFalse();
        assertThat(criteria.withParentCustomer(UUID.randomUUID()).awaitingPickup()).isFalse();
    }

    private Shipment customerParcel(Instant receivedAt) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("HUB1-000001").trackingNumber("12345678901")
                .bookingBranchId(HUB).status(ShipmentStatus.BOOKED)
                .bookedAt(BookedAt.CUSTOMER).pickupReceivedAt(receivedAt)
                .build();
        shipment.setCompanyId(COMPANY);
        shipment.setId(UUID.randomUUID());
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    /** Criteria API mocks: "awaiting" = booked at the customer and not yet received. */
    @SuppressWarnings("unchecked")
    private static final class Criteria {
        final Root<Shipment> root = mock(Root.class);
        final CriteriaQuery<?> query = mock(CriteriaQuery.class);
        final CriteriaBuilder cb = mock(CriteriaBuilder.class);
        final Predicate awaiting = mock(Predicate.class);
        final Predicate notAwaiting = mock(Predicate.class);

        Criteria() {
            Path<Object> bookedAt = mock(Path.class);
            Path<Object> receivedAt = mock(Path.class);
            Predicate atCustomer = mock(Predicate.class);
            Predicate notReceived = mock(Predicate.class);
            when(root.get("bookedAt")).thenReturn(bookedAt);
            when(root.get("pickupReceivedAt")).thenReturn(receivedAt);
            when(cb.equal(bookedAt, BookedAt.CUSTOMER)).thenReturn(atCustomer);
            when(cb.isNull(receivedAt)).thenReturn(notReceived);
            when(cb.and(atCustomer, notReceived)).thenReturn(awaiting);
            when(cb.not(awaiting)).thenReturn(notAwaiting);
        }
    }
}
