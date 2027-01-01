package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.finance.domain.PendingCommissionPort;
import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.CommissionLedgerRow;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.infrastructure.ShipmentPendingCommissionDirectory;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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

/**
 * Owner rule (2027-01-01): no commission of any kind on a TBB (To Be Billed / credit) shipment —
 * not the booking branch's, not the delivery branch's DRS / weight / ODA credits. Going forward
 * only: what an old TBB shipment was already credited stays. Every other mode is unchanged.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TbbNoCommissionTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();
    private static final UUID CROSSING_HUB = UUID.randomUUID();

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentItemRepository itemRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository historyRepository;
    @Mock private PaymentModeService paymentModeService;
    @Mock private BranchService branchService;
    @Mock private com.courier.modules.crossing.application.CrossingService crossingService;
    @Mock private com.courier.shared.audit.application.AuditService auditService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.shipment.domain.DeliveryAssignmentRepository deliveryAssignmentRepository;

    private ShipmentServiceImpl service;
    private CompanySettings settings;

    @BeforeEach
    void setUp() {
        service = new ShipmentServiceImpl(shipmentRepository, itemRepository, chargeRepository,
                historyRepository, null, deliveryAssignmentRepository, null, null, null, null, null,
                null, null, paymentModeService, null, null, null, new com.courier.modules.pricing.application.PricingProperties(), null,
                null, branchService, mock(com.courier.modules.shipment.domain.BranchLookupPort.class), null,
                crossingService, null, null, null, null, null, auditService, eventPublisher, null,
                mock(com.courier.modules.shipment.domain.ShipmentAssetRepository.class), null, null,
                companySettingsService, null, null, null, null, null,
                mock(com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort.class));
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "a@test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.authorities()));
        settings = CompanySettings.builder().build();
        settings.setCommissionCreditTrigger("HUB_IN_SCAN");
        when(companySettingsService.get()).thenAnswer(i -> settings);
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        when(branchService.instantCommissionOf(BOOKING_BRANCH)).thenReturn(true);
        when(branchService.isHubBranch(CROSSING_HUB)).thenReturn(true);
        when(branchService.getById(DELIVERY_BRANCH)).thenReturn(Branch.builder().branchCode("DEL")
                .drsChargePerQty(new BigDecimal("2.00")).deliveryCommissionRatePerKg(new BigDecimal("1.00"))
                .deliveryCommissionMinWeightKg(BigDecimal.ZERO).odaChargeAmount(new BigDecimal("50")).build());
        when(crossingService.arriveAt(any(), any())).thenReturn(Optional.of(DELIVERY_BRANCH));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // -------------------------------------------------- in-scan at the final delivery branch

    @Test
    void finalInScan_tbb_noBookingCommission() {
        Shipment s = dispatched(tbb(), DELIVERY_BRANCH);

        service.inScan(DELIVERY_BRANCH, List.of(s.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        assertThat(s.getBookingCommissionCreditedAt()).isNull();
    }

    @Test
    void finalInScan_paid_stillEarnsBookingCommission() {
        Shipment s = dispatched(paid(), DELIVERY_BRANCH);

        service.inScan(DELIVERY_BRANCH, List.of(s.getTrackingNumber()), null, null, null, null);

        ArgumentCaptor<ShipmentEvent.InScanCommissionEarned> earned =
                ArgumentCaptor.forClass(ShipmentEvent.InScanCommissionEarned.class);
        verify(eventPublisher).publishEvent(earned.capture());
        assertThat(earned.getValue().branchCommission()).isEqualByComparingTo("15");
    }

    // -------------------------------------------------- in-scan at an intermediate hub

    @Test
    void hubInScan_tbb_noBookingCommission() {
        Shipment s = dispatched(tbb(), CROSSING_HUB);

        service.inScan(CROSSING_HUB, List.of(s.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        assertThat(s.getBookingCommissionCreditedAt()).isNull();
    }

    @Test
    void hubInScan_toPay_stillEarnsBookingCommission() {
        Shipment s = dispatched(toPay(), CROSSING_HUB);

        service.inScan(CROSSING_HUB, List.of(s.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    // -------------------------------------------------- delivered + POD approved

    @Test
    void delivered_tbb_noCommissionAndNoDeliveryBranchCredits() {
        settings.setCommissionCreditTrigger("DELIVERED");
        Shipment s = delivered(tbb());

        service.markPodApproved(s.getId());

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.OdaChargeApplicable.class));
        assertThat(s.getBookingCommissionCreditedAt()).isNull();
        // Marked done, so a later POD approval or mode edit never credits it after the fact.
        assertThat(s.isCommissionCredited()).isTrue();
    }

    @Test
    void delivered_toPay_stillEarnsCommissionAndDeliveryBranchCredits() {
        settings.setCommissionCreditTrigger("DELIVERED");
        Shipment s = delivered(toPay());

        service.markPodApproved(s.getId());

        verify(eventPublisher).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.OdaChargeApplicable.class));
    }

    // -------------------------------------------------- admin manual credit

    @Test
    void manualCredit_tbb_refused() {
        Shipment s = booked(tbb());

        assertThatThrownBy(() -> service.creditPendingCommission(s.getId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No commission on TBB shipments.");
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        assertThat(s.getBookingCommissionCreditedAt()).isNull();
    }

    @Test
    void manualCredit_paid_stillCredits() {
        Shipment s = booked(paid());

        service.creditPendingCommission(s.getId());

        verify(eventPublisher).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    // -------------------------------------------------- commission ledger

    @Test
    @SuppressWarnings("unchecked")
    void ledger_pendingTbbLeftOut_paidAndAlreadyCreditedTbbKept() {
        Shipment tbbPending = booked(tbb());
        Shipment paidPending = booked(paid());
        Shipment tbbOld = booked(tbb());
        tbbOld.setBookingCommissionCreditedAt(Instant.now());
        tbbOld.setBookingCommissionCreditedAmount(new BigDecimal("15"));
        when(shipmentRepository.findAll(any(Specification.class))).thenReturn(List.of(tbbPending, paidPending, tbbOld));
        when(chargeRepository.findByShipmentIdIn(any())).thenReturn(List.of(
                charge(tbbPending), charge(paidPending), charge(tbbOld)));

        List<CommissionLedgerRow> rows = service.commissionLedger(null);

        assertThat(rows).extracting(CommissionLedgerRow::shipmentId)
                .containsExactlyInAnyOrder(paidPending.getId(), tbbOld.getId());
    }

    // -------------------------------------------------- wallet pending-commission figure

    @Test
    void pendingCommission_tbbNotCounted() {
        Shipment tbbOpen = booked(tbb());
        Shipment paidOpen = booked(paid());
        when(shipmentRepository.findAllByCompanyIdAndBookingBranchIdAndStatusIn(any(), any(), any()))
                .thenReturn(List.of(tbbOpen, paidOpen));
        when(chargeRepository.findByShipmentIdIn(any())).thenReturn(List.of(charge(tbbOpen), charge(paidOpen)));
        ShipmentPendingCommissionDirectory directory = new ShipmentPendingCommissionDirectory(
                shipmentRepository, chargeRepository, branchService, paymentModeService, companySettingsService);

        PendingCommissionPort.PendingCommission pending = directory.pendingCommissionFor(BOOKING_BRANCH, COMPANY);

        assertThat(pending.bookingPending()).isEqualByComparingTo("15");
        assertThat(pending.deliveryPending()).isEqualByComparingTo("0");
    }

    // -------------------------------------------------- edits that re-post money

    @Test
    void repost_commissionFrozen_dropsOnlyCommissionEntries() {
        ShipmentMoneyPlanner.MoneyState before = new ShipmentMoneyPlanner.MoneyState(ShipmentStatus.DELIVERED, true,
                true, false, false, new BigDecimal("100"), true, new BigDecimal("10"),
                true, new BigDecimal("4"), new BigDecimal("5"), new BigDecimal("50"));
        ShipmentMoneyPlanner.MoneyState after = new ShipmentMoneyPlanner.MoneyState(ShipmentStatus.DELIVERED, true,
                false, false, false, new BigDecimal("120"), true, new BigDecimal("12"),
                true, new BigDecimal("6"), new BigDecimal("7"), new BigDecimal("50"));

        List<ShipmentMoneyPlanner.Delta> frozen =
                ShipmentMoneyPlanner.deltas(before, after, BOOKING_BRANCH, DELIVERY_BRANCH, true);
        List<ShipmentMoneyPlanner.Delta> normal =
                ShipmentMoneyPlanner.deltas(before, after, BOOKING_BRANCH, DELIVERY_BRANCH, false);

        assertThat(frozen).extracting(ShipmentMoneyPlanner.Delta::category)
                .containsExactly(SubTransactionType.SBK);
        assertThat(normal).extracting(ShipmentMoneyPlanner.Delta::category)
                .containsExactly(SubTransactionType.SBK, SubTransactionType.COM,
                        SubTransactionType.DRS, SubTransactionType.DWC);
    }

    // -------------------------------------------------- reports: Vendor Audit / Branch Statement, Commission Summary

    @Test
    @SuppressWarnings("unchecked")
    void vendorAudit_bookingCommission_dropsNewTbb_keepsPaidAndOldCreditedTbb() {
        Shipment paidS = booked(paid());
        Shipment tbbNew = booked(tbb());
        Shipment tbbOld = creditedBeforeRule(booked(tbb()));
        auditOver(List.of(paidS, tbbNew, tbbOld), List.of());

        var row = auditRow(BOOKING_BRANCH);

        assertThat(row.bookingTotalCommission()).isEqualByComparingTo("30");
        assertThat(row.totalBookedOrderCount()).isEqualTo(3L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void vendorAudit_nonAdmin_bookingCommissionLeavesOutEveryTbb() {
        Shipment paidS = booked(paid());
        Shipment tbbOld = creditedBeforeRule(booked(tbb()));
        auditOver(List.of(paidS, tbbOld), List.of());
        hideTbbMoneyFromCaller(tbbOld.getPaymentModeId());

        var row = auditRow(BOOKING_BRANCH);

        assertThat(row.bookingTotalCommission()).isEqualByComparingTo("15");
    }

    @Test
    @SuppressWarnings("unchecked")
    void vendorAudit_deliveryCommission_leavesOutDeliveredTbb() {
        Shipment paidS = shipment(paid(), ShipmentStatus.DELIVERED);
        Shipment tbbS = shipment(tbb(), ShipmentStatus.DELIVERED);
        auditOver(List.of(paidS, tbbS), List.of(
                ShipmentItem.builder().shipmentId(paidS.getId()).quantity(2).build(),
                ShipmentItem.builder().shipmentId(tbbS.getId()).quantity(3).build()));
        when(branchService.drsChargePerQtyOf(DELIVERY_BRANCH)).thenReturn(new BigDecimal("2.00"));

        var row = auditRow(DELIVERY_BRANCH);

        assertThat(row.deliveryCommission()).isEqualByComparingTo("4.00");
        assertThat(row.deliveryTotalCommission()).isEqualByComparingTo("4.00");
        assertThat(row.totalDeliveredOrderCount()).isEqualTo(2L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void commissionSummary_branchCommissionDropsNewTbb_keepsOldCreditedTbb() {
        Shipment paidS = booked(paid());
        Shipment tbbNew = booked(tbb());
        Shipment tbbOld = creditedBeforeRule(booked(tbb()));
        when(shipmentRepository.findAll(any(Specification.class))).thenReturn(List.of(paidS, tbbNew, tbbOld));
        when(chargeRepository.findByShipmentIdIn(any())).thenReturn(List.of(charge(paidS), charge(tbbNew), charge(tbbOld)));
        for (Shipment s : List.of(paidS, tbbNew, tbbOld)) {
            PaymentMode m = paymentModeService.getById(s.getPaymentModeId());
            when(paymentModeService.findByIdUnguarded(COMPANY, s.getPaymentModeId())).thenReturn(Optional.of(m));
        }

        var summary = service.commissionSummary(null);

        assertThat(summary).singleElement().satisfies(r -> {
            assertThat(r.shipmentCount()).isEqualTo(3L);
            assertThat(r.totalNetAmount()).isEqualByComparingTo("300");
            assertThat(r.commissionOnBasicFreight()).isEqualByComparingTo("20");
            assertThat(r.branchCommissionOnOtherAmount()).isEqualByComparingTo("10");
            assertThat(r.totalCommission()).isEqualByComparingTo("30");
        });
    }

    // -------------------------------------------------- helpers

    private static Shipment creditedBeforeRule(Shipment s) {
        s.setBookingCommissionCreditedAt(Instant.parse("2026-12-01T00:00:00Z"));
        s.setBookingCommissionCreditedAmount(new BigDecimal("15"));
        return s;
    }

    @SuppressWarnings("unchecked")
    private void auditOver(List<Shipment> shipments, List<ShipmentItem> items) {
        when(shipmentRepository.findAll(any(Specification.class))).thenReturn(shipments);
        when(chargeRepository.findByShipmentIdIn(any())).thenReturn(shipments.stream().map(TbbNoCommissionTest::charge).toList());
        when(itemRepository.findByShipmentIdIn(any())).thenReturn(items);
        for (Shipment s : shipments) {
            PaymentMode m = paymentModeService.getById(s.getPaymentModeId());
            when(paymentModeService.findByIdUnguarded(COMPANY, s.getPaymentModeId())).thenReturn(Optional.of(m));
        }
    }

    private com.courier.modules.shipment.domain.VendorAuditRow auditRow(UUID branch) {
        return service.vendorAudit(com.courier.modules.shipment.domain.ShipmentCriteria.none()).stream()
                .filter(r -> r.branchId().equals(branch)).findFirst().orElseThrow();
    }

    private void hideTbbMoneyFromCaller(UUID tbbModeId) {
        com.courier.modules.master.application.TbbChargeVisibility visibility =
                mock(com.courier.modules.master.application.TbbChargeVisibility.class);
        when(visibility.hiddenModes()).thenReturn(tbbModeId::equals);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tbbVisibility", visibility);
    }


    private static PaymentMode tbb() {
        PaymentMode m = mode("TBB");
        m.setRequiresCreditAccount(true);
        return m;
    }

    private static PaymentMode paid() {
        PaymentMode m = mode("PAID");
        m.setCollectAtBooking(true);
        return m;
    }

    private static PaymentMode toPay() {
        PaymentMode m = mode("TO_PAY");
        m.setCollectAtDelivery(true);
        return m;
    }

    private static PaymentMode mode(String code) {
        PaymentMode m = new PaymentMode();
        m.setId(UUID.randomUUID());
        m.setCode(code);
        m.setName(code);
        return m;
    }

    private Shipment dispatched(PaymentMode mode, UUID nextStop) {
        Shipment s = shipment(mode, ShipmentStatus.DISPATCHED);
        s.setNextLocationId(nextStop);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, s.getTrackingNumber())).thenReturn(Optional.of(s));
        return s;
    }

    private Shipment delivered(PaymentMode mode) {
        Shipment s = shipment(mode, ShipmentStatus.DELIVERED);
        when(itemRepository.findAllByShipmentIdWithinCompany(s.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(2).build()));
        return s;
    }

    private Shipment booked(PaymentMode mode) {
        return shipment(mode, ShipmentStatus.BOOKED);
    }

    private Shipment shipment(PaymentMode mode, ShipmentStatus status) {
        Shipment s = Shipment.builder()
                .shipmentNumber("SHP" + UUID.randomUUID().toString().substring(0, 8))
                .trackingNumber("AWB" + UUID.randomUUID().toString().substring(0, 8))
                .bookingDate(LocalDate.of(2027, 1, 1))
                .bookingBranchId(BOOKING_BRANCH).deliveryBranchId(DELIVERY_BRANCH)
                .paymentModeId(mode.getId())
                .actualWeight(new BigDecimal("5.000")).chargeableWeight(new BigDecimal("5.000"))
                .numberOfPackages(1)
                .status(status)
                .build();
        s.setId(UUID.randomUUID());
        s.setCompanyId(COMPANY);
        s.setVersion(0L);
        when(paymentModeService.getById(mode.getId())).thenReturn(mode);
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(charge(s)));
        return s;
    }

    private static ShipmentCharge charge(Shipment s) {
        return ShipmentCharge.builder().shipmentId(s.getId())
                .netAmount(new BigDecimal("100"))
                .commissionOnBasicFreight(new BigDecimal("10"))
                .branchCommissionOnOtherAmount(new BigDecimal("5"))
                .odaCharge(new BigDecimal("20"))
                .companyCommissionOnBasicFreight(new BigDecimal("3"))
                .totalCommission(new BigDecimal("15"))
                .build();
    }
}
