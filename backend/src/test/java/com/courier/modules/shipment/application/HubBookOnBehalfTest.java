package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.company.domain.User;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.Route;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.BranchShipmentSequenceRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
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
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Hub "Book on behalf of": the chosen branch pays, prices, numbers and earns as if it had booked;
 * the parcel stays at the hub. Setup mirrors {@code BookedAtCustomerBookingTest}.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HubBookOnBehalfTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID CP = UUID.randomUUID();
    private static final UUID SERVICE_TYPE = UUID.randomUUID();
    private static final UUID PACKAGE_TYPE = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();
    private static final String NOT_HUB = "Only a hub can book on behalf of another branch.";
    private static final String NOT_A_HUB_TARGET = "Book on behalf of is for branches, CPs and vendors, not hubs.";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentItemRepository itemRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentInvoiceRepository invoiceRepository;
    @Mock private BranchShipmentSequenceRepository branchShipmentSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.ReleasedShipmentNumberRepository releasedShipmentNumberRepository;
    @Mock private CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    @Mock private BranchService branchService;
    @Mock private UserService userService;
    @Mock private WalletService walletService;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private FreightCalculationService freightCalculationService;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private PricingEngine pricingEngine;
    @Spy private PricingProperties pricingProperties = new PricingProperties();
    @Mock private com.courier.shared.audit.application.AuditService auditService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;

    @Mock private com.courier.modules.shipment.domain.CompanyDrsSequenceRepository companyDrsSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.DeliveryAssignmentRepository deliveryAssignmentRepository;

    @InjectMocks private ShipmentServiceImpl service;

    private Branch hub;
    private Branch cp;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        signInAs(Roles.BRANCH_MANAGER);
        User me = new User();
        me.setBranchId(HUB);
        when(userService.getCurrent()).thenReturn(me);

        hub = Branch.builder().branchCode("PNHUB").branchName("PUNE HUB").branchType(BranchType.HUB).city("Pune").build();
        hub.setId(HUB);
        cp = Branch.builder().branchCode("KOTH").branchName("Kothrud CP").branchType(BranchType.CP).city("Kothrud")
                .commissionOnBasicFreight(new BigDecimal("10")).build();
        cp.setId(CP);
        when(branchService.getById(HUB)).thenReturn(hub);
        // The hub login may not "see" the CP directly: only the in-company read returns it.
        when(branchService.getById(CP)).thenThrow(new com.courier.shared.exception.ResourceNotFoundException("Branch", CP));
        when(branchService.getByIdInCompany(CP)).thenReturn(cp);
        when(branchService.isHubBranch(HUB)).thenReturn(true);
        when(branchService.instantCommissionOf(CP)).thenReturn(true);

        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        when(chargeRepository.save(any(ShipmentCharge.class))).thenAnswer(i -> i.getArgument(0));
        when(branchShipmentSequenceRepository.nextValue()).thenReturn(1L);
        when(companyShipmentSequenceRepository.nextValue()).thenReturn(1L);

        ServiceType serviceType = new ServiceType();
        serviceType.setCode("STD");
        serviceType.setDeliveryDays(2);
        when(serviceTypeService.getById(SERVICE_TYPE)).thenReturn(serviceType);
        PackageType packageType = new PackageType();
        packageType.setCode("BOX");
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType);
        PaymentMode paid = new PaymentMode();
        paid.setCode("PAID");
        paid.setCollectAtBooking(true);
        when(paymentModeService.getById(PAID)).thenReturn(paid);

        BigDecimal zero = BigDecimal.ZERO;
        BigDecimal hundred = new BigDecimal("100.00");
        PricingResult priced = new PricingResult(mock(Route.class), mock(Rate.class), new BigDecimal("5.000"), zero,
                new BigDecimal("5.000"), hundred, zero, zero, zero, zero, zero, List.of(), zero, zero, zero,
                hundred, null);
        when(pricingEngine.calculate(any())).thenReturn(priced);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new FreightCalculationResult(UUID.randomUUID(), CP, "KOTH", "Kothrud CP",
                        UUID.randomUUID(), "MUM", "Mumbai", UUID.randomUUID(), "400008", "Mumbai",
                        new BigDecimal("5.000"), "1-15 KG", new BigDecimal("20.00"), hundred, false, zero, hundred));
        when(companySettingsService.get()).thenReturn(CompanySettings.builder().toPayCharge(zero)
                .commissionCreditTrigger("HUB_IN_SCAN").build());

        Wallet wallet = Wallet.builder().availableBalance(new BigDecimal("5000")).build();
        when(walletService.getOrCreateForBranch(CP)).thenReturn(wallet);
        when(walletService.getForBranch(CP)).thenThrow(new com.courier.shared.exception.ResourceNotFoundException("Wallet", CP));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void hubBooksForCp_branchOwnsTheMoneyAndNumber_parcelAtHub() {
        Shipment created = service.create(create(HUB, CP, null));

        assertThat(created.getBookingBranchId()).isEqualTo(CP);
        assertThat(created.getBookedByBranchId()).isEqualTo(HUB);
        assertThat(created.getCurrentLocationId()).isEqualTo(HUB);
        assertThat(created.originBranchId()).isEqualTo(HUB);
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(created.getShipmentNumber()).startsWith("KOTH-");
        assertThat(created.getFromCity()).isEqualTo("Kothrud");
        // Priced at the CP's rates.
        verify(freightCalculationService).calculate(eq(CP), any(), any(), any(), any(), any(), any());
    }

    @Test
    void hubBooksForCp_debitsTheCpWallet_andCreditsItsCommissionAtOnce() {
        Shipment created = service.create(create(HUB, CP, null));

        // Balance read from the CP's wallet; the debit event names the CP, flagged on behalf.
        verify(walletService).getOrCreateForBranch(CP);
        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, atLeastOnce()).publishEvent(events.capture());
        ShipmentEvent.PrepaidBookingConfirmed debit = events.getAllValues().stream()
                .filter(ShipmentEvent.PrepaidBookingConfirmed.class::isInstance)
                .map(ShipmentEvent.PrepaidBookingConfirmed.class::cast).findFirst().orElseThrow();
        assertThat(debit.bookingBranchId()).isEqualTo(CP);
        assertThat(debit.onBehalf()).isTrue();
        // Already at a hub: under "first in-scan at a hub" the CP's commission is earned now.
        ShipmentEvent.InScanCommissionEarned commission = events.getAllValues().stream()
                .filter(ShipmentEvent.InScanCommissionEarned.class::isInstance)
                .map(ShipmentEvent.InScanCommissionEarned.class::cast).findFirst().orElseThrow();
        assertThat(commission.bookingBranchId()).isEqualTo(CP);
        assertThat(commission.branchCommission()).isPositive();
        assertThat(created.getBookingCommissionCreditedAt()).isNotNull();
    }

    @Test
    void hubBooksForCp_refusedWhenTheCpWalletIsShort() {
        when(walletService.getOrCreateForBranch(CP)).thenReturn(Wallet.builder().availableBalance(BigDecimal.ONE).build());

        assertThatThrownBy(() -> service.create(create(HUB, CP, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("Insufficient wallet balance");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void hubBooksForCp_historySaysOnBehalf() {
        service.create(create(HUB, CP, null));

        ArgumentCaptor<ShipmentStatusHistory> history = ArgumentCaptor.forClass(ShipmentStatusHistory.class);
        verify(historyRepository).save(history.capture());
        assertThat(history.getValue().getRemarks()).isEqualTo("Booked by PUNE HUB on behalf of Kothrud CP");
        assertThat(history.getValue().getBranchId()).isEqualTo(HUB);
    }

    @Test
    void onBehalfShipment_isWaitingAtTheHub_forManifestAndDrs() {
        Shipment created = service.create(create(HUB, CP, null));
        created.setId(UUID.randomUUID());
        created.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(created.getId(), COMPANY)).thenReturn(Optional.of(created));

        // Manifest Creation at the hub: position is the hub, not the CP.
        UUID manifest = UUID.randomUUID();
        Shipment attached = service.attachToManifest(created.getId(), manifest, HUB, UUID.randomUUID(), null, false);
        assertThat(attached.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);

        // Off the manifest it is BOOKED at the hub again, as a hub's own booking would be.
        Shipment detached = service.detachFromManifest(created.getId(), manifest);
        assertThat(detached.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(detached.getCurrentLocationId()).isEqualTo(HUB);
    }

    @Test
    void onBehalfShipment_goesOutOnTheHubsDrs() {
        Shipment created = service.create(create(HUB, CP, null));
        created.setId(UUID.randomUUID());
        created.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(created.getId(), COMPANY)).thenReturn(Optional.of(created));
        when(companySettingsService.get()).thenReturn(CompanySettings.builder().toPayCharge(BigDecimal.ZERO).build());

        var result = service.assignOutForDelivery(List.of(created.getId()), null, "Ravi", "9876500000",
                null, null, null);

        assertThat(result.results()).singleElement().satisfies(o -> assertThat(o.success()).as(o.message()).isTrue());
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    void bookedAtCustomer_onBehalf_isTheHubsPickup_andNoCommissionYet() {
        Shipment created = service.create(create(HUB, CP, BookedAt.CUSTOMER));

        assertThat(created.isAwaitingPickup()).isTrue();
        assertThat(created.getBookingCommissionCreditedAt()).isNull();
        created.setId(UUID.randomUUID());
        created.setCompanyId(COMPANY);
        when(shipmentRepository.findByIdWithinCompany(created.getId(), COMPANY)).thenReturn(Optional.of(created));

        Shipment picked = service.attachToPickupManifest(created.getId(), UUID.randomUUID(), HUB, "PM-1");
        assertThat(picked.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
    }

    @Test
    void preview_pricesTheCp_andShowsItsWallet() {
        ShipmentService.ShipmentPreview preview = service.preview(create(HUB, CP, null));

        verify(freightCalculationService).calculate(eq(CP), any(), any(), any(), any(), any(), any());
        assertThat(preview.walletAvailable()).isEqualByComparingTo("5000");
    }

    @Test
    void cpLogin_mayNotBookOnBehalf() {
        Branch otherCp = Branch.builder().branchCode("BAN").branchName("Baner CP").branchType(BranchType.CP).build();
        UUID otherId = UUID.randomUUID();
        otherCp.setId(otherId);
        when(branchService.getById(otherId)).thenReturn(otherCp);

        assertThatThrownBy(() -> service.create(create(otherId, CP, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_HUB);
        assertThatThrownBy(() -> service.preview(create(otherId, CP, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_HUB);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void userOfAnotherBranch_mayNotUseTheHubToBookOnBehalf() {
        User me = new User();
        me.setBranchId(UUID.randomUUID());
        when(userService.getCurrent()).thenReturn(me);

        assertThatThrownBy(() -> service.create(create(HUB, CP, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_HUB);
    }

    @Test
    void hubOnlyUser_mayBookOnBehalf() {
        User me = new User();
        me.setHubId(HUB);
        when(userService.getCurrent()).thenReturn(me);

        assertThat(service.create(create(HUB, CP, null)).getBookingBranchId()).isEqualTo(CP);
    }

    @Test
    void companyAdminActingAsHub_mayBookOnBehalf() {
        signInAs(Roles.COMPANY_ADMIN);
        when(userService.getCurrent()).thenReturn(new User());

        assertThat(service.create(create(HUB, CP, null)).getBookedByBranchId()).isEqualTo(HUB);
    }

    @Test
    void anotherHub_refused_onCreateAndPreview() {
        UUID otherHub = UUID.randomUUID();
        Branch nashik = Branch.builder().branchCode("NSHUB").branchName("NASHIK HUB").branchType(BranchType.HUB).build();
        nashik.setId(otherHub);
        when(branchService.getByIdInCompany(otherHub)).thenReturn(nashik);

        assertThatThrownBy(() -> service.create(create(HUB, otherHub, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_A_HUB_TARGET);
        assertThatThrownBy(() -> service.preview(create(HUB, otherHub, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NOT_A_HUB_TARGET);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void inactiveBranch_refused() {
        cp.deactivate();

        assertThatThrownBy(() -> service.create(create(HUB, CP, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Kothrud CP is not active, so nothing can be booked for it.");
    }

    @Test
    void onBehalfOfTheHubItself_isAnOrdinaryHubBooking() {
        when(freightCalculationService.calculate(eq(HUB), any(), any(), any(), any(), any(), any()))
                .thenReturn(new FreightCalculationResult(UUID.randomUUID(), HUB, "PNHUB", "PUNE HUB",
                        UUID.randomUUID(), "MUM", "Mumbai", UUID.randomUUID(), "400008", "Mumbai",
                        new BigDecimal("5.000"), "1-15 KG", new BigDecimal("20.00"), new BigDecimal("100.00"), false,
                        BigDecimal.ZERO, new BigDecimal("100.00")));
        when(walletService.walletNotApplicable(HUB)).thenReturn(true);

        Shipment created = service.create(create(HUB, HUB, null));

        assertThat(created.getBookingBranchId()).isEqualTo(HUB);
        assertThat(created.getBookedByBranchId()).isNull();
    }

    // ---------------------------------------------------------------- who may work it afterwards

    /** An on-behalf shipment as it is stored, ready to edit or cancel. */
    private Shipment booked() {
        Shipment created = service.create(create(HUB, CP, null));
        created.setId(UUID.randomUUID());
        created.setCompanyId(COMPANY);
        created.setVersion(0L);
        when(shipmentRepository.findByIdWithinCompany(created.getId(), COMPANY)).thenReturn(Optional.of(created));
        return created;
    }

    private void placedAt(UUID branchId) {
        User me = new User();
        me.setBranchId(branchId);
        when(userService.getCurrent()).thenReturn(me);
    }

    @Test
    void userOfAnUnrelatedBranch_mayNotEditOrCancelIt() {
        Shipment shipment = booked();
        placedAt(UUID.randomUUID());

        assertThatThrownBy(() -> service.update(shipment.getId(), update(null)))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(shipment.getId(), "Wrong parcel"))
                .isInstanceOf(com.courier.shared.exception.ResourceNotFoundException.class);
    }

    @Test
    void theBookingHubsUser_mayEditAndCancelIt() {
        Shipment shipment = booked();

        assertThat(service.update(shipment.getId(), update(null)).getBookingBranchId()).isEqualTo(CP);
        assertThat(service.cancel(shipment.getId(), "Wrong parcel").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    void companyAdmin_mayEditAndCancelIt() {
        Shipment shipment = booked();
        signInAs(Roles.COMPANY_ADMIN);
        when(userService.getCurrent()).thenReturn(new User());

        assertThat(service.update(shipment.getId(), update(null)).getBookingBranchId()).isEqualTo(CP);
        assertThat(service.cancel(shipment.getId(), "Wrong parcel").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    void theChosenBranchsOwnUser_worksItAsItsOwn() {
        Shipment shipment = booked();
        placedAt(CP);
        // The CP's own user sees its own branch, as for any shipment it booked.
        org.mockito.Mockito.doReturn(cp).when(branchService).getById(CP);

        assertThat(service.update(shipment.getId(), update(null)).getBookingBranchId()).isEqualTo(CP);
        assertThat(service.cancel(shipment.getId(), "Wrong parcel").getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    void commissionAlreadyCredited_bookedAtCannotTurnToCustomer() {
        Shipment shipment = booked();
        assertThat(shipment.getBookingCommissionCreditedAt()).isNotNull();

        assertThatThrownBy(() -> service.update(shipment.getId(), update(BookedAt.CUSTOMER)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Commission already credited; Booked at can't change to Customer.");
    }

    private static com.courier.modules.shipment.application.command.UpdateShipmentCommand update(BookedAt bookedAt) {
        return new com.courier.modules.shipment.application.command.UpdateShipmentCommand(
                0L, "411001", "400008",
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAID,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, null, null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"), null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, bookedAt);
    }

    private void signInAs(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "hub@test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private static CreateShipmentCommand create(UUID bookingBranch, UUID onBehalfOf, BookedAt bookedAt) {
        return new CreateShipmentCommand(
                bookingBranch, null, "411001", "400008",
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAID,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, null, null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"), null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, bookedAt, onBehalfOf);
    }
}
