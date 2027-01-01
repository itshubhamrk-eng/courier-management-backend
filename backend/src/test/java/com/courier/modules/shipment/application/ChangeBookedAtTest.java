package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.User;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.Ticks;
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
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Changing "Booked at" from the shipment page: {@link ShipmentServiceImpl#changeBookedAt}. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChangeBookedAtTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final String NOT_HUB = "Booked at Customer is only for hub bookings.";
    private static final String LOCKED = "Booked at can only change while the shipment is booked and on no manifest.";
    private static final String NOT_YOURS =
            "You can change Booked at only for shipments booked at your own branch or hub.";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private BranchService branchService;
    @Mock private UserService userService;
    @Mock private Ticks ticks;
    @Mock private com.courier.shared.audit.application.AuditService auditService;

    @InjectMocks private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        signIn(Roles.COMPANY_ADMIN);
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        branchIs(BranchType.HUB);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "ticks", ticks);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void hubToCustomer_whileBookedNoManifest_changesAndWritesHistory() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        Shipment changed = service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L);

        assertThat(changed.getBookedAt()).isEqualTo(BookedAt.CUSTOMER);
        assertThat(changed.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        ArgumentCaptor<ShipmentStatusHistory> row = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(row.capture());
        assertThat(row.getValue().getRemarks()).isEqualTo("Booked at changed to Customer");
        assertThat(row.getValue().getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(row.getValue().getPreviousStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(row.getValue().getShipmentId()).isEqualTo(shipment.getId());
        assertThat(row.getValue().getCompanyId()).isEqualTo(COMPANY);
    }

    @Test
    void customerToHub_writesHubRemark() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.HUB, null).getBookedAt())
                .isEqualTo(BookedAt.HUB);
        ArgumentCaptor<ShipmentStatusHistory> row = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(row.capture());
        assertThat(row.getValue().getRemarks()).isEqualTo("Booked at changed to Hub");
    }

    @Test
    void sameValue_isNoOp() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
        verify(shipmentRepository, never()).save(any());
        verify(historyRepository, never()).save(any());
    }

    @Test
    void manifestCreated_refused() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.MANIFEST_CREATED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(LOCKED);
        verifyNothingSaved();
    }

    @Test
    void onManifest_refused() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, UUID.randomUUID());

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.HUB, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(LOCKED);
        verifyNothingSaved();
    }

    @Test
    void customer_forNonHubBookingBranch_refused() {
        branchIs(BranchType.CP);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_HUB);
        verifyNothingSaved();
    }

    @Test
    void customer_forMsrtc_refused() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);
        shipment.setFlowType(FlowType.MSRTC);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_HUB);
        verifyNothingSaved();
    }

    @Test
    void staleVersion_refused() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 7L))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verifyNothingSaved();
    }

    @Test
    void ownHubUser_withoutEditTick_allowed() {
        signIn(Roles.OPERATOR);
        when(ticks.can("shipment-search", "UPDATE")).thenReturn(false);
        deskTick(true);
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getBranchId()).thenReturn(BRANCH);
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
    }

    @Test
    void hubOnlyUser_ofBookingHub_allowed() {
        signIn(Roles.OPERATOR);
        when(ticks.can("shipment-search", "UPDATE")).thenReturn(false);
        deskTick(true);
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getHubId()).thenReturn(BRANCH);
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
    }

    @Test
    void otherBranchUser_withoutEditTick_refused() {
        signIn(Roles.OPERATOR);
        when(ticks.can("shipment-search", "UPDATE")).thenReturn(false);
        deskTick(true);
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getBranchId()).thenReturn(UUID.randomUUID());
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_YOURS);
        verifyNothingSaved();
    }

    @Test
    void otherBranchUser_withEditTick_allowed() {
        signIn(Roles.OPERATOR);
        when(ticks.can("shipment-search", "UPDATE")).thenReturn(true);
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getBranchId()).thenReturn(UUID.randomUUID());
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
    }

    @Test
    void ownHubDriver_withoutDeskTicks_refused() {
        signIn("DRIVER");
        when(ticks.can("shipment-search", "UPDATE")).thenReturn(false);
        deskTick(false);
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getBranchId()).thenReturn(BRANCH);
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_YOURS);
        verifyNothingSaved();
    }

    @Test
    void ownHubUser_withOnlyBookingTick_allowed() {
        signIn(Roles.OPERATOR);
        when(ticks.can(any(), any())).thenReturn(false);
        when(ticks.canAny(any(String[].class))).thenAnswer(i -> {
            for (Object a : i.getArguments()) {
                Object[] pairs = a instanceof Object[] arr ? arr : new Object[] {a};
                for (Object p : pairs) {
                    if ("booking:CREATE".equals(p)) {
                        return true;
                    }
                }
            }
            return false;
        });
        User me = org.mockito.Mockito.mock(User.class);
        when(me.getHubId()).thenReturn(BRANCH);
        when(userService.getCurrent()).thenReturn(me);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThat(service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
    }

    @Test
    void historyRow_hasNoBranch_likeOtherBookedRows() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        service.changeBookedAt(shipment.getId(), BookedAt.CUSTOMER, 0L);

        ArgumentCaptor<ShipmentStatusHistory> row = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(row.capture());
        assertThat(row.getValue().getBranchId()).isNull();
    }

    @Test
    void timeline_skipsBookedAtRows() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, null);
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(java.util.List.of(
                historyRow(shipment, null, ShipmentStatus.BOOKED, "Booked"),
                historyRow(shipment, ShipmentStatus.BOOKED, ShipmentStatus.BOOKED, "Booked at changed to Customer")));

        var reached = service.timeline(shipment.getId()).stream().filter(ShipmentService.TimelineStep::completed).toList();

        assertThat(reached).extracting(ShipmentService.TimelineStep::status).containsExactly(ShipmentStatus.BOOKED);
    }

    private static ShipmentStatusHistory historyRow(Shipment s, ShipmentStatus previous, ShipmentStatus status, String remarks) {
        return ShipmentStatusHistory.builder().shipmentId(s.getId()).previousStatus(previous).status(status)
                .remarks(remarks).changedAt(java.time.Instant.now()).build();
    }

    private void deskTick(boolean allowed) {
        when(ticks.canAny(any(String[].class))).thenReturn(allowed);
    }

    @Test
    void nullBookedAt_refused() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.changeBookedAt(shipment.getId(), null, 0L))
                .isInstanceOf(BusinessRuleException.class);
        verifyNothingSaved();
    }

    private void verifyNothingSaved() {
        verify(shipmentRepository, never()).save(any());
        verify(historyRepository, never()).save(any());
    }

    private static void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "user@test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private void branchIs(BranchType type) {
        when(branchService.getById(any()))
                .thenReturn(Branch.builder().branchCode("HUB1").branchType(type).build());
    }

    private Shipment existing(BookedAt bookedAt, ShipmentStatus status, UUID manifestId) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("HUB1-000001").trackingNumber("12345678901")
                .bookingDate(LocalDate.of(2026, 7, 30)).bookingBranchId(BRANCH)
                .pickupPincode("411001").deliveryPincode("400008")
                .actualWeight(new BigDecimal("5")).chargeableWeight(new BigDecimal("5"))
                .bookedAt(bookedAt).status(status).manifestId(manifestId)
                .build();
        shipment.setCompanyId(COMPANY);
        shipment.setId(UUID.randomUUID());
        shipment.setVersion(0L);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }
}
