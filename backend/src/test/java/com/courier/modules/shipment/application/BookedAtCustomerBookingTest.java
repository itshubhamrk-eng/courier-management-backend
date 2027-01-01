package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.CompanySettingsService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanySettings;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.master.domain.Route;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.BranchShipmentSequenceRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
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

/** "Booked at Customer" on booking and on edit; setup mirrors {@code ShipmentServiceImplTest}. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookedAtCustomerBookingTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID SERVICE_TYPE = UUID.randomUUID();
    private static final UUID PACKAGE_TYPE = UUID.randomUUID();
    private static final UUID PAYMENT_MODE = UUID.randomUUID();
    private static final String NOT_HUB = "Booked at Customer is only for hub bookings.";
    private static final String LOCKED = "Booked at can only change while the shipment is booked and on no manifest.";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentItemRepository itemRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentChargeRepository chargeRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository historyRepository;
    @Mock private com.courier.modules.shipment.domain.ShipmentInvoiceRepository invoiceRepository;
    @Mock private BranchShipmentSequenceRepository branchShipmentSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.ReleasedShipmentNumberRepository releasedShipmentNumberRepository;
    @Mock private CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    @Mock private BranchService branchService;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private FreightCalculationService freightCalculationService;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private PricingEngine pricingEngine;
    @Spy private PricingProperties pricingProperties = new PricingProperties();
    @Mock private com.courier.shared.audit.application.AuditService auditService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private CompanySettingsService companySettingsService;

    @InjectMocks private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser user = new AuthenticatedUser(
                UUID.randomUUID(), COMPANY, "admin@test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));

        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        when(branchShipmentSequenceRepository.nextValue()).thenReturn(1L);
        when(companyShipmentSequenceRepository.nextValue()).thenReturn(1L);
        branchIs(BranchType.HUB);

        ServiceType serviceType = new ServiceType();
        serviceType.setCode("STD");
        serviceType.setDeliveryDays(2);
        when(serviceTypeService.getById(SERVICE_TYPE)).thenReturn(serviceType);
        PackageType packageType = new PackageType();
        packageType.setCode("BOX");
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType);
        PaymentMode toPay = new PaymentMode();
        toPay.setCode("TO_PAY");
        toPay.setCollectAtDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(toPay);

        BigDecimal zero = BigDecimal.ZERO;
        BigDecimal hundred = new BigDecimal("100.00");
        PricingResult priced = new PricingResult(mock(Route.class), mock(Rate.class), new BigDecimal("5.000"), zero,
                new BigDecimal("5.000"), hundred, zero, zero, zero, zero, zero, List.of(), zero, zero, zero,
                hundred, null);
        when(pricingEngine.calculate(any())).thenReturn(priced);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new FreightCalculationResult(UUID.randomUUID(), BRANCH, "HUB1", "Pune Hub",
                        UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), "400008", "Pune",
                        new BigDecimal("5.000"), "1-15 KG", new BigDecimal("20.00"), hundred, false, zero, hundred));
        when(companySettingsService.get())
                .thenReturn(CompanySettings.builder().toPayCharge(zero).build());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void createAtHubBranchWithCustomer_savesCustomerAndAwaiting() {
        Shipment created = service.create(create(BookedAt.CUSTOMER));

        assertThat(created.getBookedAt()).isEqualTo(BookedAt.CUSTOMER);
        assertThat(created.isAwaitingPickup()).isTrue();
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    void createWithoutBookedAt_defaultsHub() {
        Shipment created = service.create(create(null));

        assertThat(created.getBookedAt()).isEqualTo(BookedAt.HUB);
        assertThat(created.isAwaitingPickup()).isFalse();
    }

    @Test
    void createAtCpWithCustomer_rejected() {
        branchIs(BranchType.CP);

        assertThatThrownBy(() -> service.create(create(BookedAt.CUSTOMER)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(NOT_HUB);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void previewAtCpWithCustomer_rejected() {
        branchIs(BranchType.CP);

        assertThatThrownBy(() -> service.preview(create(BookedAt.CUSTOMER)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(NOT_HUB);
    }

    @Test
    void createMsrtcWithCustomer_rejected() {
        assertThatThrownBy(() -> service.create(create(BookedAt.CUSTOMER, com.courier.modules.shipment.domain.FlowType.MSRTC)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(NOT_HUB);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void updateToCustomer_msrtcShipment_rejected() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);
        shipment.setFlowType(com.courier.modules.shipment.domain.FlowType.MSRTC);

        assertThatThrownBy(() -> service.update(shipment.getId(), update(BookedAt.CUSTOMER)))
                .hasMessage(NOT_HUB);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void pickupReceived_isNoLongerAwaiting() {
        Shipment shipment = Shipment.builder().bookedAt(BookedAt.CUSTOMER).build();
        Instant at = Instant.now();

        shipment.markPickupReceived(at);

        assertThat(shipment.getPickupReceivedAt()).isEqualTo(at);
        assertThat(shipment.isAwaitingPickup()).isFalse();
    }

    @Test
    void updateBookedAt_whileBookedNoManifest_changes() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThat(service.update(shipment.getId(), update(BookedAt.CUSTOMER)).getBookedAt())
                .isEqualTo(BookedAt.CUSTOMER);
        assertThat(service.update(shipment.getId(), update(BookedAt.HUB)).getBookedAt())
                .isEqualTo(BookedAt.HUB);
    }

    @Test
    void updateBookedAt_onManifest_rejected() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, UUID.randomUUID());

        assertThatThrownBy(() -> service.update(shipment.getId(), update(BookedAt.HUB)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(LOCKED);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void updateBookedAt_pastBooked_rejected() {
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.READY_FOR_MANIFEST, null);

        assertThatThrownBy(() -> service.update(shipment.getId(), update(BookedAt.CUSTOMER)))
                .hasMessage(LOCKED);
    }

    @Test
    void updateToCustomer_atCp_rejected() {
        branchIs(BranchType.CP);
        Shipment shipment = existing(BookedAt.HUB, ShipmentStatus.BOOKED, null);

        assertThatThrownBy(() -> service.update(shipment.getId(), update(BookedAt.CUSTOMER)))
                .hasMessage(NOT_HUB);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    void updateWithoutBookedAt_keepsStoredValue_evenOnManifest() {
        Shipment shipment = existing(BookedAt.CUSTOMER, ShipmentStatus.BOOKED, UUID.randomUUID());

        assertThat(service.update(shipment.getId(), update(null)).getBookedAt()).isEqualTo(BookedAt.CUSTOMER);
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
                .paymentModeId(PAYMENT_MODE).serviceTypeId(SERVICE_TYPE)
                .actualWeight(new BigDecimal("5")).chargeableWeight(new BigDecimal("5"))
                .bookedAt(bookedAt).status(status).manifestId(manifestId)
                .build();
        shipment.setCompanyId(COMPANY);
        shipment.setId(UUID.randomUUID());
        shipment.setVersion(0L);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    private static List<ShipmentItemCommand> box() {
        return List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                null, null, null, null, false, false));
    }

    private static CreateShipmentCommand create(BookedAt bookedAt) {
        return create(bookedAt, null);
    }

    private static CreateShipmentCommand create(BookedAt bookedAt, com.courier.modules.shipment.domain.FlowType flowType) {
        return new CreateShipmentCommand(
                BRANCH, null, "411001", "400008",
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, null, null, null, null, box(),
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, flowType, null,
                null, null, null, null, null, null, null, null, null, bookedAt);
    }

    private static UpdateShipmentCommand update(BookedAt bookedAt) {
        return new UpdateShipmentCommand(
                0L, "411001", "400008",
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, null, null, null, null, box(),
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, bookedAt);
    }
}
