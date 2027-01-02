package com.courier.modules.shipment.application;

import org.mockito.ArgumentCaptor;
import java.util.Map;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentInvoice;
import com.courier.modules.shipment.application.command.ShipmentGstCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.Route;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.BranchShipmentSequenceRepository;
import com.courier.modules.shipment.domain.ReleasedShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shipment Booking rules, with every collaborator mocked — mirrors
 * {@code rate.application.RateServiceImplTest} / {@code customer.application
 * .CustomerServiceImplTest}'s shape. This module orchestrates other modules rather than
 * re-deciding their own rules, so most fixtures here are stand-ins the Pricing Engine (or
 * Master) is trusted to have already validated in its own test suite. Sender/receiver are
 * plain text (V18) — no Customer module mock is wired in here any more. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();
    private static final UUID CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID SERVICE_TYPE = UUID.randomUUID();
    private static final UUID PACKAGE_TYPE = UUID.randomUUID();
    private static final UUID PAYMENT_MODE = UUID.randomUUID();
    private static final String PICKUP_PINCODE = "411001";
    private static final String DELIVERY_PINCODE = "400008";

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentItemRepository itemRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private ShipmentDocumentRepository documentRepository;
    @Mock private DeliveryAssignmentRepository deliveryAssignmentRepository;
    @Mock private com.courier.modules.shipment.domain.DeliveryAttemptRepository deliveryAttemptRepository;
    @Mock private BranchShipmentSequenceRepository branchShipmentSequenceRepository;
    @Mock private ReleasedShipmentNumberRepository releasedShipmentNumberRepository;
    @Mock private CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    @Mock private com.courier.modules.shipment.domain.CompanyDrsSequenceRepository companyDrsSequenceRepository;
    @Mock private com.courier.modules.company.application.UserService userService;
    @Mock private com.courier.modules.company.application.BranchService branchService;
    @Mock private com.courier.modules.shipment.domain.BranchLookupPort branchLookup;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.crossing.application.CrossingService crossingService;
    @Mock private com.courier.modules.support.application.TicketService ticketService;
    @Mock private com.courier.modules.support.application.TicketCategoryService ticketCategoryService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private FreightCalculationService freightCalculationService;
    @Mock private com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort boxRates;
    @Mock private com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private RateService rateService;
    @Mock private RouteService routeService;
    @Mock private PricingEngine pricingEngine;
    @Mock private WalletService walletService;
    @Mock private AuditService auditService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private FileStoragePort fileStoragePort;
    @Mock private ShipmentAssetRepository shipmentAssetRepository;
    @Mock private com.courier.modules.shipment.domain.DeliveryDispatchOtpRepository deliveryDispatchOtpRepository;
    @Mock private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Mock private com.courier.modules.company.application.CompanySettingsService companySettingsService;
    @Mock private com.courier.modules.communication.application.CommunicationSettingService communicationSettingService;
    @Mock private com.courier.modules.communication.application.provider.SmsProvider smsProvider;
    @Mock private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Mock private com.courier.modules.shipment.domain.ShipmentInvoiceRepository invoiceRepository;
    @Mock private com.courier.modules.shipment.domain.GstStateLookupPort gstStateLookup;

    private ShipmentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ShipmentServiceImpl(shipmentRepository, itemRepository, chargeRepository,
                historyRepository, documentRepository, deliveryAssignmentRepository, deliveryAttemptRepository,
                branchShipmentSequenceRepository, releasedShipmentNumberRepository, companyShipmentSequenceRepository, companyDrsSequenceRepository,
                serviceTypeService, packageTypeService, paymentModeService,
                rateService, routeService, pricingEngine, new PricingProperties(), walletService,
                userService, branchService, branchLookup, customerService, crossingService, ticketService, ticketCategoryService,
                ewayBillService, freightCalculationService,
                applicableChargesCalculator, auditService, eventPublisher, fileStoragePort, shipmentAssetRepository,
                deliveryDispatchOtpRepository, passwordEncoder, companySettingsService, communicationSettingService,
                smsProvider, objectMapper,
                invoiceRepository, gstStateLookup, boxRates);

        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.COMPANY_ADMIN);

        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(i -> i.getArgument(0));
        when(branchShipmentSequenceRepository.nextValue()).thenReturn(1L);
        when(companyShipmentSequenceRepository.nextValue()).thenReturn(1L);
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE").build());
        when(itemRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(chargeRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(historyRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        when(serviceTypeService.getById(SERVICE_TYPE)).thenReturn(serviceType(2));
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType(null));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(false));

        PricingResult defaultPricing = pricingResult(new BigDecimal("136.00"));
        when(pricingEngine.calculate(any())).thenReturn(defaultPricing);

        // Matches defaultPricing's own freight (100.00) / odaCharge (ZERO) so the freight
        // and ODA deltas net to zero — every pre-existing net-amount/commission assertion
        // below stays valid without needing to know about District Level Freight at all.
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        // To-Pay charge zeroed here so the many TO_PAY-mode tests below keep their own,
        // charge-unrelated expectations; the To-Pay charge tests set it explicitly.
        when(companySettingsService.get())
                .thenReturn(com.courier.modules.company.domain.CompanySettings.builder()
                        .toPayCharge(BigDecimal.ZERO).build());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------- create

    @Test
    @DisplayName("a TO_PAY booking computes weight from the item grid, prices through the "
            + "engine, persists items/charges/history, and never touches the wallet")
    void bookingSucceeds() {
        // Zeroed explicitly: this test is about the item-grid-to-engine wiring, not the
        // minimum chargeable weight floor (covered by its own test below) — otherwise the
        // booking's 5.000kg would floor to the @BeforeEach stub's entity default (15.000).
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .defaultChargeableWeightKg(BigDecimal.ZERO).build());

        Shipment created = service.create(command());

        assertThat(created.getShipmentNumber()).isEqualTo("PUNE-000001");
        assertThat(created.getTrackingNumber()).matches("\\d{11}");
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        assertThat(created.getActualWeight()).isEqualByComparingTo("5.000");
        assertThat(created.getChargeableWeight()).isEqualByComparingTo("5.000");
        assertThat(created.getExpectedDeliveryDate())
                .isEqualTo(created.getBookingDate().plusDays(2));
        assertThat(created.getSenderName()).isEqualTo("Asha Shah");
        assertThat(created.getReceiverName()).isEqualTo("Rahul Verma");
        assertThat(created.getPickupPincode()).isEqualTo(PICKUP_PINCODE);
        assertThat(created.getDeliveryPincode()).isEqualTo(DELIVERY_PINCODE);
        assertThat(created.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        // Delivery Branch is resolved (see priceIt/freight calc, unchanged) purely to price
        // this booking — never persisted any more. Load Sheet assigns it for real later.
        assertThat(created.getDeliveryBranchId()).isNull();
        assertThat(created.getNextLocationId()).isNull();

        verify(itemRepository).save(any());
        verify(chargeRepository).save(any());
        verify(historyRepository).save(any());
        verify(walletService, never()).getForBranch(any());
        verify(eventPublisher, never()).publishEvent(any());
        verify(customerService).findOrCreateForBooking("Asha Shah", "9876543210");
        verify(customerService).findOrCreateForBooking("Rahul Verma", "9876500000");
        verify(crossingService, never()).createLegs(any(), any(), any());
    }

    // ------------------------------------------------------------------- GST data (E-Way Bill Phase 1)

    /** A copy of a command record with some components replaced, by component name. */
    @SuppressWarnings("unchecked")
    private static <R extends Record> R with(R record, Map<String, Object> changes) {
        try {
            var components = record.getClass().getRecordComponents();
            Object[] args = new Object[components.length];
            Class<?>[] types = new Class<?>[components.length];
            for (int i = 0; i < components.length; i++) {
                types[i] = components[i].getType();
                args[i] = changes.containsKey(components[i].getName())
                        ? changes.get(components[i].getName())
                        : components[i].getAccessor().invoke(record);
            }
            return (R) record.getClass().getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static EwayBillDataCommand ewayBlock(String ewayBillNumber) {
        return new EwayBillDataCommand(ewayBillNumber, "INV-1", LocalDate.of(2026, 7, 30), null, null, null, null,
                null, null, null, null, null, null, null, null, null);
    }

    private static ShipmentItemCommand gstItem(String name, String hsn, String invoiceNumber) {
        return new ShipmentItemCommand(name, 2, new BigDecimal("2.500"), null, null, null, null, false, false,
                hsn, "NOS", new BigDecimal("500"), null, null, new BigDecimal("18"), null, invoiceNumber);
    }

    /** The company's E-Way Bill limit, ₹49,000: strictly over it is "required", as EwayBillServiceImpl. */
    private void limit49000() {
        when(ewayBillService.isRequired(any())).thenAnswer(inv -> {
            BigDecimal v = inv.getArgument(0);
            return v != null && v.compareTo(new BigDecimal("49000")) > 0;
        });
    }

    private static ShipmentGstCommand invoices(ShipmentGstCommand.Invoice... invoices) {
        return new ShipmentGstCommand(List.of(invoices), null, null);
    }

    @Test
    @DisplayName("E-Way Bill No per invoice: an invoice over the limit with no number refuses booking and preview")
    void invoiceOverLimitNeedsItsEwayNumber() {
        limit49000();
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("62000"),
                "declaredValue", new BigDecimal("62000"),
                "gst", invoices(new ShipmentGstCommand.Invoice("INV-001", null, new BigDecimal("62000"), null, null))));

        assertThatThrownBy(() -> service.create(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Invoice INV-001 is ₹62,000: enter its E-Way Bill No (12 or 14 digits).");
        assertThatThrownBy(() -> service.preview(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("INV-001");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("E-Way Bill No per invoice: exactly at the limit is not over it, so the number is optional")
    void invoiceAtLimitIsOptional() {
        limit49000();
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("49000"),
                "declaredValue", new BigDecimal("49000"),
                "gst", invoices(new ShipmentGstCommand.Invoice("INV-001", null, new BigDecimal("49000"), null, null))));

        service.create(c);

        verify(invoiceRepository).save(any());
    }

    @Test
    @DisplayName("E-Way Bill No per invoice: a number that is not 12 or 14 digits is refused, even below the limit")
    void invoiceEwayNumberMustBe12Or14Digits() {
        limit49000();
        for (String wrong : List.of("12345", "1234567890123", "33100012345A")) {
            CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("1000"),
                    "gst", invoices(new ShipmentGstCommand.Invoice("INV-001", null, new BigDecimal("1000"), null, wrong))));
            assertThatThrownBy(() -> service.create(c))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Invoice INV-001: an E-Way Bill No is 12 or 14 digits.");
        }
    }

    @Test
    @DisplayName("E-Way Bill No per invoice: stored with the invoice, 12 or 14 digits, blank below the limit is fine")
    void invoiceEwayNumbersAreStored() {
        limit49000();
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("63000"),
                "declaredValue", new BigDecimal("63000"), "ewayBill", ewayBlock("331000123456"),
                "gst", invoices(
                        new ShipmentGstCommand.Invoice("INV-001", null, new BigDecimal("50000"), null, " 3310 0012 3456 "),
                        new ShipmentGstCommand.Invoice("INV-002", null, new BigDecimal("12000"), null, "33100012345678"),
                        new ShipmentGstCommand.Invoice("INV-003", null, new BigDecimal("1000"), null, null))));

        service.create(c);

        ArgumentCaptor<ShipmentInvoice> saved = ArgumentCaptor.forClass(ShipmentInvoice.class);
        verify(invoiceRepository, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(ShipmentInvoice::getEwayBillNumber)
                .containsExactly("331000123456", "33100012345678", null);
    }

    @Test
    @DisplayName("E-Way Bill No per invoice: invoices all under the limit but a total over it still go to "
            + "the GSP generate path (no number needed, HSN checked)")
    void invoicesUnderLimitKeepGspGeneration() {
        limit49000();
        ShipmentGstCommand gst = invoices(
                new ShipmentGstCommand.Invoice("INV-1", null, new BigDecimal("30000"), null, null),
                new ShipmentGstCommand.Invoice("INV-2", null, new BigDecimal("30000"), null, null));
        CreateShipmentCommand noHsn = with(command(), Map.of("invoiceValue", new BigDecimal("60000"),
                "declaredValue", new BigDecimal("60000"), "ewayBill", ewayBlock(null), "gst", gst));
        assertThatThrownBy(() -> service.create(noHsn))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("HSN code");

        CreateShipmentCommand withHsn = with(noHsn, Map.of("items",
                List.of(gstItem("Box", "8471", "INV-1"), gstItem("Bag", "4202", "INV-2"))));
        service.create(withHsn);

        verify(ewayBillService).generatePartAForShipment(any(), any(), any());
    }

    @Test
    @DisplayName("E-Way Bill required and none typed: an item with no HSN code refuses the booking")
    void ewayBillRequiredNeedsHsn() {
        limit49000();
        // Two invoices under the limit: neither needs its own number, so the GSP path applies.
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("60000"),
                "declaredValue", new BigDecimal("60000"), "ewayBill", ewayBlock(null),
                "gst", invoices(new ShipmentGstCommand.Invoice("INV-1", null, new BigDecimal("30000"), null),
                        new ShipmentGstCommand.Invoice("INV-2", null, new BigDecimal("30000"), null))));

        assertThatThrownBy(() -> service.create(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("HSN code")
                .hasMessageContaining("Box");
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("E-Way Bill required but the consignor's number is typed: no HSN code needed")
    void typedEwayBillNumberNeedsNoHsn() {
        when(ewayBillService.isRequired(any())).thenReturn(true);
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("60000"),
                "declaredValue", new BigDecimal("60000"), "ewayBill", ewayBlock("331000123456")));

        service.create(c);

        ArgumentCaptor<ShipmentInvoice> invoice = ArgumentCaptor.forClass(ShipmentInvoice.class);
        verify(invoiceRepository).save(invoice.capture());
        assertThat(invoice.getValue().getInvoiceNumber()).isEqualTo("INV-1");
        assertThat(invoice.getValue().getInvoiceValue()).isEqualByComparingTo("60000");
        // One invoice: the E-Way Bill block's number is that invoice's own.
        assertThat(invoice.getValue().getEwayBillNumber()).isEqualTo("331000123456");
        verify(ewayBillService).generatePartAForShipment(any(), any(), any());
    }

    @Test
    @DisplayName("GST block: invoices saved in order, items linked, GSTIN normalised, state codes resolved")
    void gstBlockIsStored() {
        when(gstStateLookup.gstStateCodeForPincode(DELIVERY_PINCODE)).thenReturn(java.util.Optional.of("29"));
        ShipmentGstCommand gst = new ShipmentGstCommand(
                List.of(new ShipmentGstCommand.Invoice("INV-1", LocalDate.of(2026, 7, 29), new BigDecimal("600"), null),
                        new ShipmentGstCommand.Invoice("INV-2", LocalDate.of(2026, 7, 29), new BigDecimal("400"), null)),
                new ShipmentGstCommand.Party(" 27aapfu0939f1zv ", "Asha Traders", "Pune"),
                new ShipmentGstCommand.Party("URP", null, "Bengaluru"));
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("1000"), "gst", gst,
                "items", List.of(gstItem("Box", "8471", "INV-1"), gstItem("Bag", "4202", "inv-2"))));

        Shipment created = service.create(c);

        assertThat(created.getSenderGstin()).isEqualTo("27AAPFU0939F1ZV");
        assertThat(created.getSenderTradeName()).isEqualTo("Asha Traders");
        assertThat(created.getSenderStateCode()).isEqualTo("27");
        assertThat(created.getReceiverGstin()).isNull();
        assertThat(created.getReceiverPlace()).isEqualTo("Bengaluru");
        assertThat(created.getReceiverStateCode()).isEqualTo("29");
        assertThat(created.getInvoiceNumber()).isEqualTo("INV-1 (₹600), INV-2 (₹400)");

        ArgumentCaptor<ShipmentInvoice> invoices = ArgumentCaptor.forClass(ShipmentInvoice.class);
        verify(invoiceRepository, org.mockito.Mockito.times(2)).save(invoices.capture());
        assertThat(invoices.getAllValues()).extracting(ShipmentInvoice::getInvoiceNumber).containsExactly("INV-1", "INV-2");
        assertThat(invoices.getAllValues()).extracting(ShipmentInvoice::getSortOrder).containsExactly(0, 1);

        ArgumentCaptor<ShipmentItem> items = ArgumentCaptor.forClass(ShipmentItem.class);
        verify(itemRepository, org.mockito.Mockito.times(2)).save(items.capture());
        assertThat(items.getAllValues().get(0).getInvoiceId()).isEqualTo(invoices.getAllValues().get(0).getId());
        assertThat(items.getAllValues().get(1).getInvoiceId()).isEqualTo(invoices.getAllValues().get(1).getId());
        assertThat(items.getAllValues().get(0).getHsnCode()).isEqualTo("8471");
        assertThat(items.getAllValues().get(0).getQuantityUnit()).isEqualTo(com.courier.shared.gst.QuantityUnit.NOS);
        assertThat(items.getAllValues().get(0).getIgstRate()).isEqualByComparingTo("18");
    }

    @Test
    @DisplayName("GST block: invoice values that do not add up to the invoice value refuse the booking")
    void invoiceTotalMustMatch() {
        ShipmentGstCommand gst = new ShipmentGstCommand(
                List.of(new ShipmentGstCommand.Invoice("INV-1", null, new BigDecimal("600"), null),
                        new ShipmentGstCommand.Invoice("INV-2", null, new BigDecimal("300"), null)),
                null, null);
        CreateShipmentCommand c = with(command(), Map.of("invoiceValue", new BigDecimal("1000"), "gst", gst));

        assertThatThrownBy(() -> service.create(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("add up to 900");
    }

    @Test
    @DisplayName("GST block: an item naming an invoice the shipment does not carry is refused")
    void itemInvoiceMustExist() {
        ShipmentGstCommand gst = new ShipmentGstCommand(
                List.of(new ShipmentGstCommand.Invoice("INV-1", null, null, null),
                        new ShipmentGstCommand.Invoice("INV-2", null, null, null)),
                null, null);
        CreateShipmentCommand c = with(command(), Map.of("gst", gst,
                "items", List.of(gstItem("Box", "8471", "INV-9"))));

        assertThatThrownBy(() -> service.create(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("INV-9");
    }

    @Test
    @DisplayName("a consignor GSTIN with a wrong check character is refused")
    void badGstinRefused() {
        ShipmentGstCommand gst = new ShipmentGstCommand(List.of(),
                new ShipmentGstCommand.Party("27AAPFU0939F1ZA", null, null), null);
        CreateShipmentCommand c = with(command(), Map.of("gst", gst));

        assertThatThrownBy(() -> service.create(c))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("27AAPFU0939F1ZA");
    }

    @Test
    @DisplayName("a booking below the company's minimum chargeable weight prices at the "
            + "minimum, not its own lighter actual/volumetric weight; one above it prices "
            + "at its own weight, unfloored")
    void chargeableWeightNeverPricesBelowTheCompanyMinimum() {
        // @BeforeEach's stub already carries the entity default (15.000kg) — command()'s
        // 5.000kg item has no dimensions, so actual == volumetric-less chargeable == 5.000
        // before the floor.
        Shipment belowMinimum = service.create(command());
        assertThat(belowMinimum.getActualWeight()).isEqualByComparingTo("5.000");
        assertThat(belowMinimum.getChargeableWeight()).isEqualByComparingTo("15.000");

        // Same @BeforeEach stub (15.000kg minimum) — a 16.000kg item is above it, so it
        // prices at its own weight instead.
        CreateShipmentCommand aboveMinimum = new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("16.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
        Shipment aboveMinimumShipment = service.create(aboveMinimum);
        assertThat(aboveMinimumShipment.getActualWeight()).isEqualByComparingTo("16.000");
        assertThat(aboveMinimumShipment.getChargeableWeight()).isEqualByComparingTo("16.000");
    }

    @Test
    @DisplayName("a crossing booking sets nextLocationId to the crossing branch (not the "
            + "delivery branch) and creates a CrossingDetail for it")
    void crossingBookingCreatesCrossingDetail() {
        Shipment created = service.create(
                command("Asha Shah", "221B Baker Street, Pune", "9876543210", true, CROSSING_BRANCH));

        assertThat(created.getCurrentLocationId()).isEqualTo(BOOKING_BRANCH);
        assertThat(created.getNextLocationId()).isEqualTo(CROSSING_BRANCH);

        verify(crossingService).createLegs(created.getId(), List.of(CROSSING_BRANCH), null);
    }

    @Test
    @DisplayName("crossing without a crossing branch is refused before anything is persisted")
    void crossingWithoutBranchRejected() {
        assertThatThrownBy(() -> service.create(
                command("Asha Shah", "221B Baker Street, Pune", "9876543210", true, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("crossing");

        verify(shipmentRepository, never()).save(any());
        verify(crossingService, never()).createLegs(any(), any(), any());
    }

    // ------------------------------------------------------------- District Level Freight

    @Test
    @DisplayName("booking is blocked before anything is persisted when no District Level "
            + "Freight configuration exists for this From Station + District")
    void bookingBlockedWithoutFreightConfiguration() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException(
                        "No District Level Freight configuration exists for ICHALKARANJI -> Pune."));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");

        verify(shipmentRepository, never()).save(any());
        verify(chargeRepository, never()).save(any());
        verify(itemRepository, never()).save(any());
        verify(walletService, never()).getForBranch(any());
    }

    @Test
    @DisplayName("the freight amount persisted on the charge row is District Level Freight's "
            + "own figure, not the Pricing Engine's — the Pricing Engine is still consulted "
            + "for fuel/handling/insurance/discount/round-off only")
    void persistedFreightComesFromDistrictLevelFreight() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), BigDecimal.ZERO));

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("170.0000");
        // Fuel/handling/insurance are still whatever the (unchanged) Pricing Engine call
        // returned — see the default stub in setUp().
        assertThat(captor.getValue().getFuelCharge()).isEqualByComparingTo("10.00");
        assertThat(captor.getValue().getHandlingCharge()).isEqualByComparingTo("5.00");
    }

    @Test
    @DisplayName("an ODA destination's freight-calculation charge becomes the shipment's own "
            + "ODA line when the booking clerk types no manual override")
    void districtFreightOdaChargeAppliesByDefault() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getOdaCharge()).isEqualByComparingTo("250.0000");
    }

    @Test
    @DisplayName("a manual ODA override at booking still replaces District Level Freight's "
            + "own ODA figure — the 0.30.3 override behaviour is unchanged")
    void manualOdaOverrideStillWinsOverDistrictFreight() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("170.00"), new BigDecimal("250.00")));

        service.create(commandWithOdaOverride(new BigDecimal("300.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getOdaCharge()).isEqualByComparingTo("300.0000");
    }

    @Test
    @DisplayName("a Rate/KG override below the calculated rate is allowed: it lowers freight and "
            + "its GST on the difference only")
    void ratePerKgOverrideBelowCalculatedRateLowersFreight() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        service.create(commandWithRatePerKgOverride(new BigDecimal("15.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // 15.00 x 5.000 = 75.00, a -25.00 delta at 18%: 20.70 - 4.50 = 16.20.
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("75.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("16.20");
    }

    @Test
    @DisplayName("a Rate/KG override above the calculated rate raises freight and its GST "
            + "on the difference only — same delta-algebra the ODA override already uses")
    void ratePerKgOverrideAboveCalculatedRateRaisesFreightAndGst() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // ratePerKgOverride 25.00 x chargeableWeight 5.000 = 125.00, vs. the Pricing
        // Engine's own (now-superseded) freight of 100.00 — a 25.00 delta, GST'd at the
        // booking branch's own 18% on the difference only: 20.70 (priced) + 4.50 = 25.20.
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("125.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("25.20");
    }

    private com.courier.modules.shipment.domain.ShipmentCharge bookAndCaptureCharge() {
        service.create(command());
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        return captor.getValue();
    }

    private void configureToPayCharge(String amount) {
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .toPayCharge(new BigDecimal(amount)).build());
    }

    @Test
    @DisplayName("a To-Pay booking gets the company's To-Pay charge added by the backend, "
            + "taxed with GST at the booking branch's rate")
    void toPayBookingAddsConfiguredChargeWithGst() {
        configureToPayCharge("50.00");

        var charge = bookAndCaptureCharge();

        assertThat(charge.getToPayCharge()).isEqualByComparingTo("50.00");
        // 20.70 (priced) + 18% of 50.00 = 9.00
        assertThat(charge.getGstAmount()).isEqualByComparingTo("29.70");
    }

    @Test
    @DisplayName("the To-Pay charge raises the stored net amount by charge + GST")
    void toPayChargeRaisesNetAmount() {
        var without = bookAndCaptureCharge();
        org.mockito.Mockito.clearInvocations(chargeRepository);
        configureToPayCharge("50.00");

        var with = bookAndCaptureCharge();

        // 59.00 before the company's round-off rule re-rounds the total
        assertThat(with.getNetAmount().subtract(without.getNetAmount()).doubleValue())
                .isBetween(55.0, 65.0);
    }

    @Test
    @DisplayName("a PAID booking never carries the To-Pay charge, whatever the setting says")
    void paidBookingHasNoToPayCharge() {
        configureToPayCharge("50.00");
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        assertThat(bookAndCaptureCharge().getToPayCharge()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a COD booking never carries the To-Pay charge — it collects at delivery "
            + "but is the consignee's money, not To-Pay freight")
    void codBookingHasNoToPayCharge() {
        configureToPayCharge("50.00");
        PaymentMode cod = paymentMode(false);
        cod.setCashOnDelivery(true);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(cod);

        assertThat(bookAndCaptureCharge().getToPayCharge()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("a company that sets the To-Pay charge to zero charges nothing on To-Pay bookings")
    void zeroConfiguredToPayChargeChargesNothing() {
        configureToPayCharge("0");

        var charge = bookAndCaptureCharge();

        assertThat(charge.getToPayCharge()).isEqualByComparingTo("0");
        assertThat(charge.getGstAmount()).isEqualByComparingTo("20.70");
    }

    @Test
    @DisplayName("a weight outside every configured slab is refused before anything is "
            + "persisted, exactly like a missing configuration")
    void unsupportedWeightBlocksBooking() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessRuleException(
                        "Weight 2001 KG is outside the configured 1-2000 KG range for ICHALKARANJI -> Pune."));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside the configured");

        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("a PREPAID booking checks the wallet balance before committing and "
            + "publishes the AFTER_COMMIT debit event")
    void prepaidBookingChecksBalanceAndPublishesEvent() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        Shipment created = service.create(command());

        verify(walletService).getForBranch(BOOKING_BRANCH);
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    // ------------------------------------------------------------ preview (mobile G9)

    @Test
    @DisplayName("preview prices like a booking but saves nothing and uses no AWB or shipment number")
    void previewPricesWithoutSaving() {
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder()
                        .defaultChargeableWeightKg(BigDecimal.ZERO).build());

        ShipmentService.ShipmentPreview preview = service.preview(command());
        Shipment booked = service.create(command());
        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> saved =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(saved.capture());

        assertThat(preview.chargeableWeight()).isEqualByComparingTo("5.000");
        assertThat(preview.walletSufficient()).isNull();
        assertThat(preview.charges().charge().getNetAmount())
                .as("same net amount the booking stores")
                .isEqualByComparingTo(saved.getValue().getNetAmount());
        // Exactly one shipment save, one sequence draw: the booking's, not the preview's.
        verify(shipmentRepository).save(any());
        verify(branchShipmentSequenceRepository).nextValue();
        assertThat(booked.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("preview of a PAID booking reports a short wallet instead of refusing")
    void previewReportsShortWallet() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("10.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        ShipmentService.ShipmentPreview preview = service.preview(command());

        assertThat(preview.walletSufficient()).isFalse();
        assertThat(preview.walletAvailable()).isEqualByComparingTo("10.00");
        verify(shipmentRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("an insufficient wallet balance refuses the booking before anything is persisted")
    void insufficientBalanceRefused() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("10.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient wallet balance");

        verify(shipmentRepository, never()).save(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    @DisplayName("the commission breakdown is computed from the booking branch's own "
            + "percentages and stored on the charge row — branch commission is taken on "
            + "freight AFTER the company's service charge is deducted, not the original freight")
    void commissionComputedFromBookingBranchPercentages() {
        // freight 100.00, otherCharges 0; PUNE's default percentages (V25): commission on
        // basic freight 10%, company service charge 10%, commission on other charges 20%
        // (so the branch keeps 80% of other charges — none here).
        // companyCommissionOnBasicFreight = 100 * 10% = 10
        // remainingFreight               = 100 - 10 = 90
        // commissionOnBasicFreight       = 90 * 10% = 9
        Shipment created = service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("9.0000");
        assertThat(captor.getValue().getBranchCommissionOnOtherAmount()).isEqualByComparingTo("0.0000");
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        // totalCommission is the branch's own lines only (9 + 0), the amount credited to its
        // wallet; the company's 10 stays in companyCommissionOnBasicFreight.
        assertThat(captor.getValue().getTotalCommission()).isEqualByComparingTo("9.0000");
        assertThat(created.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("branch commission on freight after company service charge deduction — "
            + "worked example: freight 100, service charge 10%, branch commission 20% -> "
            + "company cut 10, remaining 90, branch commission 18")
    void commissionOnRemainingFreightWorkedExample() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("18.0000");
    }

    @Test
    @DisplayName("0% company service charge — branch commission is taken on the full, "
            + "un-deducted freight")
    void commissionWithZeroServiceCharge() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(BigDecimal.ZERO)
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("0.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("20.0000");
    }

    @Test
    @DisplayName("0% branch commission — company still takes its service charge, branch gets "
            + "nothing off freight")
    void commissionWithZeroBranchCommission() {
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(BigDecimal.ZERO)
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("10.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("a different freight amount (500) still deducts the company's share first")
    void commissionWithDifferentFreightAmount() {
        // Freight is District Level Freight's own figure now, not the Pricing Engine's —
        // varying it here means restubbing freightCalculationService, not pricingResult.
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("500.00"), BigDecimal.ZERO));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .companyServiceChargePercentage(new BigDecimal("10.00"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // companyCommissionOnBasicFreight = 500 * 10% = 50; remaining = 450; branch = 450 * 20% = 90
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("50.0000");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("90.0000");
    }

    @Test
    @DisplayName("a decimal freight amount rounds the same way through both cuts")
    void commissionWithDecimalFreightAmount() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("133.33"), BigDecimal.ZERO));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("15.00"))
                .companyServiceChargePercentage(new BigDecimal("7.50"))
                .build());

        service.create(command());

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());

        // companyCommissionOnBasicFreight = 133.33 * 7.5% = 9.99975 -> 9.9998 (HALF_UP, 4dp)
        // remaining = 133.33 - 9.9998 = 123.3302; branch = 123.3302 * 15% = 18.49953 -> 18.4995
        assertThat(captor.getValue().getCompanyCommissionOnBasicFreight()).isEqualByComparingTo("9.9998");
        assertThat(captor.getValue().getCommissionOnBasicFreight()).isEqualByComparingTo("18.4995");
    }

    @Test
    @DisplayName("a PREPAID booking's commission is not published at booking time any more — "
            + "only the debit event is")
    void prepaidBookingNoLongerPublishesCommissionAtBooking() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        Wallet wallet = mock(Wallet.class);
        when(wallet.getAvailableBalance()).thenReturn(new BigDecimal("1000.00"));
        when(walletService.getForBranch(BOOKING_BRANCH)).thenReturn(wallet);
        when(branchService.getById(any())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());

        service.create(command());

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.PrepaidBookingConfirmed.class));
    }

    // Commission-on-dispatch tests moved to ShipmentMovementServiceImplTest's scanOneIn
    // section — commission now credits on in-scan at the final delivery branch, not on
    // Trip Challan (manifest dispatch) creation. See ShipmentEvent.InScanCommissionEarned.

    @Test
    @DisplayName("dispatching a manifest no longer publishes any commission event — "
            + "commission credits later, on in-scan at the final delivery branch")
    void dispatchNeverPublishesCommission() {
        Shipment shipment = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(paymentMode(true));
        when(branchService.getById(BOOKING_BRANCH)).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());

        service.transitionToDispatched(List.of(shipment.getId()), UUID.randomUUID(), UUID.randomUUID(),
                BOOKING_BRANCH);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(chargeRepository, never()).findByShipmentIdIn(any());
    }

    @Test
    @DisplayName("markPickedUpForDirectDelivery moves a DISPATCHED shipment straight to IN_SCAN, "
            + "publishing no wallet/commission event")
    void markPickedUpForDirectDeliveryMovesToInScan() {
        Shipment shipment = existingShipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findAllByCompanyIdAndIdIn(COMPANY, List.of(shipment.getId())))
                .thenReturn(List.of(shipment));

        List<Shipment> result = service.markPickedUpForDirectDelivery(List.of(shipment.getId()));

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ReceivedAtBranch.class));
    }

    @Test
    @DisplayName("a blank sender name/address/contact is refused")
    void blankSenderRejected() {
        assertThatThrownBy(() -> service.create(command("", "", "")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("sender");
    }

    @Test
    @DisplayName("a missing pickup or delivery pincode is refused")
    void blankPincodeRejected() {
        CreateShipmentCommand withoutPincode = new CreateShipmentCommand(
                BOOKING_BRANCH, null, "", DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(withoutPincode))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("pincode");
    }

    @Test
    @DisplayName("actual weight above the package type's maximum is refused")
    void packageTypeCeilingExceeded() {
        when(packageTypeService.getById(PACKAGE_TYPE)).thenReturn(packageType(new BigDecimal("3.000")));

        assertThatThrownBy(() -> service.create(command()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("exceeds");
    }

    @Test
    @DisplayName("a manually entered shipment number is used verbatim instead of the "
            + "auto-generated one")
    void manualShipmentNumberHonored() {
        Shipment created = service.create(commandWithManualNumber("MANUAL-001"));

        assertThat(created.getShipmentNumber()).isEqualTo("MANUAL-001");
        verify(branchShipmentSequenceRepository, never()).advance(any());
    }

    @Test
    @DisplayName("a pooled serial whose number is already in use is dropped, not re-issued")
    void stalePooledSerialIsSkipped() {
        when(releasedShipmentNumberRepository.take(any()))
                .thenReturn(Optional.of(12L), Optional.of(15L));
        when(shipmentRepository.countNumberRaw(any(), org.mockito.ArgumentMatchers.eq("PUNE-000012")))
                .thenReturn(1L);

        Shipment created = service.create(command());

        assertThat(created.getShipmentNumber()).isEqualTo("PUNE-000015");
        verify(branchShipmentSequenceRepository, never()).advance(any());
    }

    @Test
    @DisplayName("when every pooled serial is stale the branch counter issues the number")
    void exhaustedPoolFallsBackToCounter() {
        when(releasedShipmentNumberRepository.take(any()))
                .thenReturn(Optional.of(12L), Optional.empty());
        when(shipmentRepository.countNumberRaw(any(), org.mockito.ArgumentMatchers.eq("PUNE-000012")))
                .thenReturn(1L);

        Shipment created = service.create(command());

        assertThat(created.getShipmentNumber()).isEqualTo("PUNE-000001");
        verify(branchShipmentSequenceRepository).advance(any());
    }

    @Test
    @DisplayName("a manual shipment number already used by this company is refused")
    void manualShipmentNumberDuplicateRejected() {
        when(shipmentRepository.existsByCompanyIdAndShipmentNumber(COMPANY, "MANUAL-001")).thenReturn(true);

        assertThatThrownBy(() -> service.create(commandWithManualNumber("MANUAL-001")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already in use");

        verify(shipmentRepository, never()).save(any());
    }

    // ------------------------------------------------------------------- cancel

    @Test
    @DisplayName("a BOOKED shipment can be cancelled")
    void cancelSucceedsFromBooked() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        Shipment cancelled = service.cancel(existing.getId(), "changed my mind");

        assertThat(cancelled.getStatus()).isEqualTo(ShipmentStatus.CANCELLED);
        verify(historyRepository).save(any());

        org.mockito.ArgumentCaptor<ShipmentEvent.Cancelled> captor =
                org.mockito.ArgumentCaptor.forClass(ShipmentEvent.Cancelled.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(existing.getShipmentNumber());

        // The old/new status pair the Activity Log's automatic filter attaches to this
        // request — see ActivityContext's own doc for why this is set here rather than
        // requiring the filter to know Shipment's domain.
        var activity = com.courier.shared.activity.application.ActivityContext.get();
        assertThat(activity).isNotNull();
        assertThat(activity.oldValue()).containsEntry("status", "BOOKED");
        assertThat(activity.newValue()).containsEntry("status", "CANCELLED");
        com.courier.shared.activity.application.ActivityContext.clear();
    }

    @Test
    @DisplayName("a DISPATCHED shipment can no longer be cancelled — it has left the branch")
    void cancelRefusedOnceDispatched() {
        Shipment existing = existingShipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.cancel(existing.getId(), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("left the branch");

        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("a cancel with no reason is refused")
    void cancelRefusedWithoutReason() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.cancel(existing.getId(), "   "))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("reason is required");

        verify(shipmentRepository, never()).save(any());
    }

    // ------------------------------------------------------------------- update

    @Test
    @DisplayName("after BOOKED only a company admin can edit a shipment")
    void updateRefusedOnceNotBooked() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment existing = existingShipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(0L)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("BOOKED");
    }

    @Test
    @DisplayName("a stale version on update is refused as a conflict")
    void staleVersionRejected() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(99L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    @DisplayName("updating a still-BOOKED shipment re-prices it and replaces the charge row")
    void updateReprices() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.empty());
        PricingResult repricedResult = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(repricedResult);

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        assertThat(updated.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(updated.getReceiverName()).isEqualTo("Rahul Verma (updated)");
        verify(chargeRepository).save(any());
        verify(itemRepository).deleteAllByShipmentIdAndCompanyId(existing.getId(), COMPANY);
    }

    // ------------------------------------------------------------ per-box customers

    @Test
    @DisplayName("booking passes the typed box count to freight calculation")
    void createPassesBoxCount() throws Exception {
        service.create(withComponent(command(), "numberOfPackages", 4));

        verify(freightCalculationService).calculate(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(4));
    }

    @Test
    @DisplayName("editing a 5-box booking without sending a box count still prices and keeps 5 boxes")
    void editingPerBoxBookingKeepsStoredBoxCount() throws Exception {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setNumberOfPackages(5);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.empty());

        Shipment updated = service.update(existing.getId(),
                withComponent(updateCommand(0L), "numberOfPackages", null));

        verify(freightCalculationService).calculate(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(5));
        assertThat(updated.getNumberOfPackages()).isEqualTo(5);
    }

    @Test
    @DisplayName("an edit that changes the box count prices the new count")
    void editingBoxCountPricesNewCount() throws Exception {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setNumberOfPackages(5);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.empty());

        Shipment updated = service.update(existing.getId(),
                withComponent(updateCommand(0L), "numberOfPackages", 7));

        verify(freightCalculationService).calculate(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(7));
        assertThat(updated.getNumberOfPackages()).isEqualTo(7);
    }

    @Test
    @DisplayName("an admin recalculation of a booked shipment prices its stored box count")
    void recalculationKeepsStoredBoxCount() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setNumberOfPackages(5);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(stored));

        service.previewRatePerKg(existing.getId(), new BigDecimal("30"), null);

        verify(freightCalculationService).calculate(any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(5));
    }

    @Test
    @DisplayName("a typed Rate/KG never turns a per-box booking into weight x rate")
    void rateOverrideIgnoredForPerBox() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(perBoxResult(new BigDecimal("100.00")));

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        // Not 25.00 x 5.000 = 125.00: the box price stands, and so does the engine's GST.
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("100.00");
        assertThat(captor.getValue().getGstAmount()).isEqualByComparingTo("20.70");
    }

    @Test
    @DisplayName("an admin Rate/KG on a booked per-box shipment leaves its box price alone")
    void adminRateOverrideIgnoredForPerBox() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(perBoxResult(new BigDecimal("100.00")));
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(stored));

        var preview = service.previewRatePerKg(existing.getId(), new BigDecimal("30"), null);

        assertThat(preview.charge().getFreight()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("a per-box booking stores no typed Rate/KG")
    void perBoxBookingStoresNoRatePerKg() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(perBoxResult(new BigDecimal("100.00")));

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<ShipmentCharge> captor = org.mockito.ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getRatePerKgOverride()).isNull();
    }

    @Test
    @DisplayName("an admin Rate/KG on a per-box shipment is refused and not audited")
    void adminRatePerKgRefusedForPerBox() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(perBoxResult(new BigDecimal("100.00")));
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.updateRatePerKg(existing.getId(), 0L, new BigDecimal("30"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Rate per KG does not apply to a per-box booking.");

        verify(chargeRepository, never()).save(any());
        verify(auditService, never()).record(any(), any(), any(), any());
        assertThat(stored.getRatePerKgOverride()).isNull();
    }

    @Test
    @DisplayName("charges say when the shipment's customer is priced per box")
    void chargesFlagPerBoxCustomer() {
        UUID customerId = UUID.randomUUID();
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setBusinessCustomerId(customerId);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().freight(BigDecimal.TEN).build()));

        assertThat(service.getCharges(existing.getId()).perBoxCustomer()).isFalse();

        when(boxRates.perBoxCustomerName(COMPANY, customerId)).thenReturn(Optional.of("Jockey"));
        assertThat(service.getCharges(existing.getId()).perBoxCustomer()).isTrue();
    }

    @Test
    @DisplayName("charges say per box for a no-customer shipment booked at a per-box CP")
    void chargesFlagPerBoxCp() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().freight(BigDecimal.TEN).build()));

        assertThat(service.getCharges(existing.getId()).perBoxCustomer()).isFalse();

        when(branchService.isPerBoxBranch(existing.getBookingBranchId())).thenReturn(true);
        assertThat(service.getCharges(existing.getId()).perBoxCustomer()).isTrue();

        // A picked customer is priced by its own rules, whatever the CP's rate type.
        existing.setBusinessCustomerId(UUID.randomUUID());
        assertThat(service.getCharges(existing.getId()).perBoxCustomer()).isFalse();
    }

    @Test
    @DisplayName("an admin Rate/KG on a per-box CP shipment is refused and not audited")
    void adminRatePerKgRefusedForCpBox() throws Exception {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(withComponent(perBoxResult(new BigDecimal("100.00")), "rateSource",
                        com.courier.modules.districtfreight.domain.FreightRateSource.CP_BOX));
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> service.updateRatePerKg(existing.getId(), 0L, new BigDecimal("30"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Rate per KG does not apply to a per-box booking.");

        verify(chargeRepository, never()).save(any());
        verify(auditService, never()).record(any(), any(), any(), any());
    }

    /** {@code c} with one record component replaced — every other component copied as is. */
    private static <T extends Record> T withComponent(T c, String name, Object value) throws Exception {
        var components = c.getClass().getRecordComponents();
        Object[] args = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            args[i] = name.equals(components[i].getName()) ? value : components[i].getAccessor().invoke(c);
        }
        @SuppressWarnings("unchecked")
        T copy = (T) c.getClass().getDeclaredConstructor(types).newInstance(args);
        return copy;
    }

    @Test
    @DisplayName("a per-box CP booking ignores and does not store a typed Rate/KG")
    void cpBoxBookingIgnoresRatePerKg() throws Exception {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(withComponent(perBoxResult(new BigDecimal("100.00")), "rateSource",
                        com.courier.modules.districtfreight.domain.FreightRateSource.CP_BOX));

        service.create(commandWithRatePerKgOverride(new BigDecimal("25.00")));

        org.mockito.ArgumentCaptor<ShipmentCharge> captor = org.mockito.ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("100.00");
        assertThat(captor.getValue().getRatePerKgOverride()).isNull();
    }

    private static FreightCalculationResult perBoxResult(BigDecimal baseFreight) {
        return new FreightCalculationResult(UUID.randomUUID(), BOOKING_BRANCH, "PUNE", "Pune Hub",
                UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune",
                new BigDecimal("5.000"), "2 boxes x ₹50", null, baseFreight, false, BigDecimal.ZERO,
                baseFreight, null, BigDecimal.ZERO,
                com.courier.modules.districtfreight.domain.DistrictFreightLevel.DISTRICT, null, null,
                com.courier.modules.districtfreight.domain.FreightRateSource.CUSTOMER_BOX, 2, new BigDecimal("50"));
    }

    @Test
    @DisplayName("an edit that sends no invoiceValue keeps the booked one and its E-Way Bill flag")
    void updateWithoutInvoiceValueKeepsBookedOne() {
        Shipment existing = highValueBookedShipment();
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);

        Shipment updated = service.update(existing.getId(),
                updateCommand(0L, new BigDecimal("60000"), null));

        assertThat(updated.getInvoiceValue()).isEqualByComparingTo("60000");
        assertThat(updated.isEwayBillRequired()).isTrue();
        verify(ewayBillService, never()).requireBookingData(any(), any());
    }

    @Test
    @DisplayName("an edit that re-sends the booked invoiceValue does not re-run the E-Way Bill gate")
    void updateWithUnchangedInvoiceValueKeepsEwayBillFlag() {
        Shipment existing = highValueBookedShipment();
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);

        Shipment updated = service.update(existing.getId(),
                updateCommand(0L, new BigDecimal("60000.00"), new BigDecimal("60000.00")));

        assertThat(updated.getInvoiceValue()).isEqualByComparingTo("60000");
        assertThat(updated.isEwayBillRequired()).isTrue();
        verify(ewayBillService, never()).requireBookingData(any(), any());
    }

    @Test
    @DisplayName("an edit that changes invoiceValue replaces it and re-runs the E-Way Bill gate")
    void updateWithChangedInvoiceValueReplacesIt() {
        Shipment existing = highValueBookedShipment();
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        when(ewayBillService.isRequired(new BigDecimal("30000"))).thenReturn(false);

        Shipment updated = service.update(existing.getId(),
                updateCommand(0L, new BigDecimal("30000"), new BigDecimal("30000")));

        assertThat(updated.getInvoiceValue()).isEqualByComparingTo("30000");
        assertThat(updated.isEwayBillRequired()).isFalse();
        verify(ewayBillService).requireBookingData(new BigDecimal("30000"), null);
    }

    @Test
    @DisplayName("an edit without E-Way Bill fields hands the old and new data to the waiting bill")
    void updateRefreshesTheWaitingEwayBill() {
        Shipment existing = highValueBookedShipment();
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);
        String oldName = existing.getReceiverName();

        service.update(existing.getId(), updateCommand(0L, new BigDecimal("60000"), null));

        var before = ArgumentCaptor.forClass(
                com.courier.modules.ewaybill.application.EwayBillService.ShipmentEwayBillContext.class);
        var after = ArgumentCaptor.forClass(
                com.courier.modules.ewaybill.application.EwayBillService.ShipmentEwayBillContext.class);
        verify(ewayBillService).refreshForShipment(org.mockito.ArgumentMatchers.eq(existing.getId()),
                before.capture(), after.capture());
        assertThat(before.getValue().consigneeName()).isEqualTo(oldName);
        assertThat(after.getValue().consigneeName()).isEqualTo("Rahul Verma (updated)");
        verify(ewayBillService, never()).noLongerRequired(any());
    }

    @Test
    void valueLoweredReleasesTheEwayBill() {
        Shipment existing = highValueBookedShipment();
        PricingResult priced = pricingResult(new BigDecimal("200.00"));
        when(pricingEngine.calculate(any())).thenReturn(priced);

        service.update(existing.getId(), updateCommand(0L, new BigDecimal("30000"), new BigDecimal("30000")));

        verify(ewayBillService).noLongerRequired(existing.getId());
        verify(ewayBillService, never()).refreshForShipment(any(), any(), any());
    }

    // ------------------------------------------------- edit at any status, money re-posted

    private static final UUID PAID_MODE = UUID.randomUUID();

    private static UpdateShipmentCommand updateCommand(UUID paymentModeId, String deliveryPincode) {
        return updateCommand(paymentModeId, deliveryPincode, 1, new BigDecimal("5.000"));
    }

    private static UpdateShipmentCommand updateCommand(UUID paymentModeId, String deliveryPincode,
                                                       int quantity, BigDecimal weight) {
        return new UpdateShipmentCommand(
                0L, PICKUP_PINCODE, deliveryPincode,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma (updated)", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, paymentModeId,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "updated", null, null, null,
                List.of(new ShipmentItemCommand("Box", quantity, weight,
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    /** A delivered PAID shipment at its delivery branch whose booking debit was 500.00. */
    private ShipmentCharge deliveredPaid(Shipment existing) {
        existing.setPaymentModeId(PAID_MODE);
        existing.setCurrentLocationId(DELIVERY_BRANCH);
        when(paymentModeService.getById(PAID_MODE)).thenReturn(paymentMode(true));
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("500.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(stored));
        return stored;
    }

    @SuppressWarnings("unchecked")
    private List<com.courier.modules.finance.application.command.ShipmentRepostCommand.Line> repostedLines() {
        org.mockito.ArgumentCaptor<com.courier.modules.finance.application.command.ShipmentRepostCommand> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.finance.application.command.ShipmentRepostCommand.class);
        verify(walletService).repostShipment(captor.capture());
        return captor.getValue().lines();
    }

    @Test
    @DisplayName("an admin can edit a delivered shipment; the booking debit moves by the change in net")
    void adminEditsDeliveredShipmentAndMoneyIsReposted() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        ShipmentCharge stored = deliveredPaid(existing);

        service.update(existing.getId(), updateCommand(PAID_MODE, DELIVERY_PINCODE));

        BigDecimal delta = stored.getNetAmount().subtract(new BigDecimal("500.00"));
        assertThat(delta.signum()).isNotZero();
        assertThat(repostedLines()).singleElement().satisfies(l -> {
            assertThat(l.category()).isEqualTo(com.courier.modules.finance.domain.SubTransactionType.SBK);
            assertThat(l.branchId()).isEqualTo(BOOKING_BRANCH);
            assertThat(l.delta()).isEqualByComparingTo(delta);
        });
    }

    private static final UUID TBB_MODE = UUID.randomUUID();

    /** A delivered shipment whose booking commission and delivery-branch credits were already
     *  credited, at a branch with 20% commission, DRS 2/qty and 1/kg delivery-weight commission. */
    private void commissionAlreadyCredited(Shipment existing) {
        existing.setBookingCommissionCreditedAt(java.time.Instant.now());
        existing.setBookingCommissionCreditedAmount(BigDecimal.ZERO);
        existing.setCommissionCredited(true);
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE")
                .commissionOnBasicFreight(new BigDecimal("20.00"))
                .drsChargePerQty(new BigDecimal("2.00"))
                .deliveryCommissionRatePerKg(new BigDecimal("1.00"))
                .deliveryCommissionMinWeightKg(BigDecimal.ZERO).build());
        when(branchService.instantCommissionOf(any())).thenReturn(true);
    }

    private PaymentMode creditTbbMode() {
        PaymentMode tbb = paymentMode(false);
        tbb.setCode("TBB");
        tbb.setName("TBB");
        tbb.setCollectAtDelivery(false);
        tbb.setRequiresCreditAccount(true);
        tbb.setId(TBB_MODE);
        when(paymentModeService.getById(TBB_MODE)).thenReturn(tbb);
        return tbb;
    }

    @Test
    @DisplayName("TBB: editing an old TBB shipment whose commission was credited moves no wallet entry at all")
    void tbbEditNeverMovesCommission() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        deliveredPaid(existing);
        creditTbbMode();
        existing.setPaymentModeId(TBB_MODE);
        commissionAlreadyCredited(existing);

        service.update(existing.getId(), updateCommand(TBB_MODE, DELIVERY_PINCODE));

        // TBB has no booking debit, TO_PAY or COD entry, and its commission entries are frozen.
        verify(walletService, never()).repostShipment(any());
        assertThat(existing.getBookingCommissionCreditedAmount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("TBB: a weight / quantity edit on a delivered TBB shipment moves no DRS or weight commission")
    void tbbWeightEditMovesNoDeliveryCredits() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        deliveredPaid(existing);
        creditTbbMode();
        existing.setPaymentModeId(TBB_MODE);
        commissionAlreadyCredited(existing);

        service.update(existing.getId(), updateCommand(TBB_MODE, DELIVERY_PINCODE, 3, new BigDecimal("20.000")));

        verify(walletService, never()).repostShipment(any());
    }

    @Test
    @DisplayName("PAID: the same weight / quantity edit still moves the delivery-weight commission")
    void paidWeightEditStillMovesDeliveryCredits() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        deliveredPaid(existing);
        commissionAlreadyCredited(existing);

        service.update(existing.getId(), updateCommand(PAID_MODE, DELIVERY_PINCODE, 3, new BigDecimal("20.000")));

        assertThat(repostedLines()).extracting(l -> l.category())
                .contains(com.courier.modules.finance.domain.SubTransactionType.DWC);
    }

    @Test
    @DisplayName("PAID: the same edit on a PAID shipment still moves its credited commission")
    void paidEditStillMovesCommission() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        deliveredPaid(existing);
        commissionAlreadyCredited(existing);

        service.update(existing.getId(), updateCommand(PAID_MODE, DELIVERY_PINCODE));

        assertThat(repostedLines()).extracting(l -> l.category())
                .contains(com.courier.modules.finance.domain.SubTransactionType.COM);
    }

    @Test
    @DisplayName("an admin switching a delivered shipment PAID to TO_PAY refunds the booking and charges TO_PAY")
    void paidToToPayOnDeliveredShipment() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        ShipmentCharge stored = deliveredPaid(existing);

        service.update(existing.getId(), updateCommand(PAYMENT_MODE, DELIVERY_PINCODE));

        assertThat(repostedLines()).extracting(l -> l.category(), l -> l.delta().stripTrailingZeros().toPlainString())
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(com.courier.modules.finance.domain.SubTransactionType.SBK, "-500"),
                        org.assertj.core.groups.Tuple.tuple(com.courier.modules.finance.domain.SubTransactionType.TPY,
                                stored.getNetAmount().stripTrailingZeros().toPlainString()));
    }

    @Test
    @DisplayName("a cancelled shipment cannot be edited, even by an admin")
    void cancelledShipmentLocked() {
        Shipment existing = existingShipment(ShipmentStatus.CANCELLED);
        deliveredPaid(existing);

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(PAID_MODE, DELIVERY_PINCODE)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("cancelled");
        verify(walletService, never()).repostShipment(any());
    }

    @Test
    @DisplayName("after BOOKED the route (pincodes) cannot change — it is already on manifests")
    void routeLockedAfterBooked() {
        Shipment existing = existingShipment(ShipmentStatus.DISPATCHED);
        deliveredPaid(existing);

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(PAID_MODE, "560001")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("pincode");
    }

    @Test
    @DisplayName("an edit that changes the amount of a shipment on a live customer invoice is refused")
    void invoicedShipmentAmountLocked() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        deliveredPaid(existing);
        when(shipmentRepository.isOnLiveInvoice(COMPANY, existing.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.update(existing.getId(), updateCommand(PAID_MODE, DELIVERY_PINCODE)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("invoice");
        verify(walletService, never()).repostShipment(any());
    }

    @Test
    @DisplayName("the admin payment-mode switch works after delivery and re-posts both sides")
    void changePaymentModeAfterDelivery() {
        Shipment existing = existingShipment(ShipmentStatus.DELIVERED);
        ShipmentCharge stored = deliveredPaid(existing);
        existing.setVersion(0L);
        PaymentMode paid = paymentMode(true);
        paid.setName("Paid");
        PaymentMode toPay = paymentMode(false);
        toPay.setName("To Pay");
        toPay.setId(PAYMENT_MODE);
        paid.setId(PAID_MODE);
        when(paymentModeService.getById(PAID_MODE)).thenReturn(paid);
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(toPay);

        service.changePaymentMode(existing.getId(), 0L, PAYMENT_MODE);

        assertThat(repostedLines()).extracting(l -> l.category())
                .containsExactlyInAnyOrder(com.courier.modules.finance.domain.SubTransactionType.SBK,
                        com.courier.modules.finance.domain.SubTransactionType.TPY);
        assertThat(existing.getPaymentModeId()).isEqualTo(PAYMENT_MODE);
        verify(walletService, never()).refundBookingDebit(any());
    }

    /** BOOKED, invoice = declared = 60000, E-Way Bill required — NAGPUR_MAIN-000006's shape. */
    private Shipment highValueBookedShipment() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setDeclaredValue(new BigDecimal("60000"));
        existing.setInvoiceValue(new BigDecimal("60000"));
        existing.setEwayBillRequired(true);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.empty());
        return existing;
    }

    // ------------------------------------------------------------- uploadShipmentImage

    @Test
    @DisplayName("uploadShipmentImage refuses a file extension outside the accepted image set")
    void uploadShipmentImageRefusesUnacceptedExtension() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.uploadShipmentImage(existing.getId(),
                new ShipmentService.UploadShipmentImageCommand(new byte[]{1}, "photo.mp4", "video/mp4")))
                .isInstanceOf(BusinessRuleException.class);
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadShipmentImage stores the file and records it as a BOOKING asset")
    void uploadShipmentImageHappyPath() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY))
                .thenReturn(Optional.of(existing));
        when(fileStoragePort.upload(any())).thenReturn(new FileStoragePort.StoredFile(
                "https://bucket.s3.amazonaws.com/shipment-photo/x.jpg", "shipment-photo/x.jpg"));

        String url = service.uploadShipmentImage(existing.getId(),
                new ShipmentService.UploadShipmentImageCommand(new byte[]{1, 2, 3}, "photo.JPG", "image/jpeg"));

        assertThat(url).isEqualTo("https://bucket.s3.amazonaws.com/shipment-photo/x.jpg");
        var captor = org.mockito.ArgumentCaptor.forClass(
                com.courier.modules.shipment.domain.ShipmentAsset.class);
        verify(shipmentAssetRepository).save(captor.capture());
        assertThat(captor.getValue().getAssetType())
                .isEqualTo(com.courier.modules.shipment.domain.ShipmentAssetType.BOOKING);
        assertThat(captor.getValue().getKind()).isEqualTo("PHOTO");
        assertThat(captor.getValue().getAssetUrl()).isEqualTo("https://bucket.s3.amazonaws.com/shipment-photo/x.jpg");
    }

    @Test
    @DisplayName("a TBB booking by a non-admin still prices and stores its freight — only what is shown changes")
    void nonAdminTbbBookingStillStoresFreight() {
        signedIn(Roles.OPERATOR);
        hideFromCaller(PAYMENT_MODE);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        service.create(commandWithRatePerKgOverride(null));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(captor.capture());
        assertThat(captor.getValue().getFreight()).isEqualByComparingTo("100.00");
        assertThat(captor.getValue().getNetAmount()).isPositive();
    }

    @Test
    @DisplayName("a non-admin's TBB booking screen asks for the zone extras it could not see; the server adds "
            + "them on top of the desk's own Other Charges. Without the ask, Other Charges stand as sent.")
    void nonAdminTbbBookingStoresZoneExtras() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced(new BigDecimal("40.00")));

        signedIn(Roles.OPERATOR);
        hideFromCaller(PAYMENT_MODE);
        service.create(commandWithOther(null, true));
        service.create(commandWithOther(new BigDecimal("5.00"), true));
        service.create(commandWithOther(new BigDecimal("5.00"), null));   // mobile app / Instant Booking
        signedIn(Roles.COMPANY_ADMIN);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tbbVisibility", null);
        service.create(commandWithOther(new BigDecimal("40.00"), true));  // admin saw and sent them itself

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository, org.mockito.Mockito.times(4)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(c -> c.getOtherCharges().stripTrailingZeros().toPlainString())
                .containsExactly("40", "45", "5", "40");
    }

    private static FreightCalculationResult zonePriced(BigDecimal extras) {
        return new FreightCalculationResult(UUID.randomUUID(), BOOKING_BRANCH, "PUNE", "Pune Hub",
                UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune",
                new BigDecimal("5.000"), "Zone A", new BigDecimal("20.00"), new BigDecimal("100.00"), false,
                BigDecimal.ZERO, new BigDecimal("100.00"), "Zone A", extras);
    }

    @Test
    @DisplayName("report totals leave TBB amounts out for a non-admin, keep them for Company Admin")
    void summaryTotalsLeaveTbbOutForNonAdmin() {
        UUID tbbMode = UUID.randomUUID();
        Shipment tbb = existingShipment(ShipmentStatus.BOOKED);
        tbb.setPaymentModeId(tbbMode);
        tbb.setBookingBranchId(BOOKING_BRANCH);
        Shipment paid = existingShipment(ShipmentStatus.BOOKED);
        paid.setId(UUID.randomUUID());
        paid.setBookingBranchId(BOOKING_BRANCH);
        when(shipmentRepository.findAll(org.mockito.ArgumentMatchers.<org.springframework.data.jpa.domain.Specification<Shipment>>any()))
                .thenReturn(List.of(tbb, paid));
        when(chargeRepository.findByShipmentIdIn(any())).thenReturn(List.of(
                com.courier.modules.shipment.domain.ShipmentCharge.builder().shipmentId(tbb.getId())
                        .netAmount(new BigDecimal("500")).build(),
                com.courier.modules.shipment.domain.ShipmentCharge.builder().shipmentId(paid.getId())
                        .netAmount(new BigDecimal("120")).build()));
        var criteria = new com.courier.modules.shipment.api.ShipmentMapper(null, null)
                .toCriteria(org.mockito.Mockito.mock(com.courier.modules.shipment.api.dto.ShipmentSearchRequest.class));

        var manager = org.mockito.Mockito.mock(com.courier.modules.company.domain.User.class);
        when(manager.getBranchId()).thenReturn(BOOKING_BRANCH);
        when(userService.getCurrent()).thenReturn(manager);
        signedIn(Roles.BRANCH_MANAGER);
        hideFromCaller(tbbMode);
        assertThat(service.summaryStats(criteria).totalNetAmount()).isEqualByComparingTo("120");
        assertThat(service.branchPerformance(criteria).get(0).totalNetAmount()).isEqualByComparingTo("120");
        assertThat(service.commissionSummary(criteria).get(0).totalNetAmount()).isEqualByComparingTo("120");

        signedIn(Roles.COMPANY_ADMIN);
        assertThat(service.summaryStats(criteria).totalNetAmount()).isEqualByComparingTo("620");
    }

    /** Wires the real TBB rule, with these payment modes as the company's TBB modes. */
    private void hideFromCaller(UUID... tbbModes) {
        var repo = org.mockito.Mockito.mock(com.courier.modules.master.domain.PaymentModeRepository.class);
        when(repo.findTbbModeIds(any())).thenReturn(List.of(tbbModes));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tbbVisibility",
                new com.courier.modules.master.application.TbbChargeVisibility(repo));
    }

    // ---------------------------------------------------------------- helpers

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "admin@legacy.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static CreateShipmentCommand msrtcCommand(java.util.UUID deliveryBranchId, boolean crossing) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, crossing,
                crossing ? List.of(java.util.UUID.randomUUID()) : null, null, null, null, null, null,
                null, null, null, null, null, null, null,
                com.courier.modules.shipment.domain.FlowType.MSRTC, deliveryBranchId);
    }

    @Test
    @DisplayName("an MSRTC booking is written straight to its delivery branch, as MSRTC")
    void msrtcBookingCarriesDeliveryBranch() {
        java.util.UUID to = java.util.UUID.randomUUID();
        when(branchLookup.findBranch(to, COMPANY)).thenReturn(java.util.Optional.of(
                new com.courier.modules.shipment.domain.BranchLookupPort.BranchRef(to, "SAT", "Satara", true)));

        Shipment created = service.create(msrtcCommand(to, false));

        assertThat(created.getFlowType()).isEqualTo(com.courier.modules.shipment.domain.FlowType.MSRTC);
        assertThat(created.getDeliveryBranchId()).isEqualTo(to);
        assertThat(created.getNextLocationId()).isEqualTo(to);
    }

    @Test
    @DisplayName("an MSRTC booking is refused without a delivery branch, to itself, to an unknown "
            + "branch, or with crossing")
    void msrtcBookingRules() {
        java.util.UUID unknown = java.util.UUID.randomUUID();
        when(branchLookup.findBranch(unknown, COMPANY)).thenReturn(java.util.Optional.empty());

        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(null, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(BOOKING_BRANCH, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(unknown, false)));
        org.junit.jupiter.api.Assertions.assertThrows(com.courier.shared.exception.BusinessRuleException.class,
                () -> service.create(msrtcCommand(java.util.UUID.randomUUID(), true)));
    }

    // ------------------------------------------------------------------- Rate Not Setup

    private static final UUID TBB_CUSTOMER = UUID.randomUUID();

    private static PaymentMode tbbMode() {
        PaymentMode mode = new PaymentMode();
        mode.setCode("TBB");
        mode.setRequiresCreditAccount(true);
        return mode;
    }

    private static FreightCalculationResult unpricedResult() {
        return new FreightCalculationResult(null, BOOKING_BRANCH, "PUNE", "Pune Hub", UUID.randomUUID(), "PUN",
                "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune", new BigDecimal("5.000"), "Rate not set up",
                null, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO,
                com.courier.modules.districtfreight.domain.DistrictFreightLevel.DISTRICT, null, null,
                com.courier.modules.districtfreight.domain.FreightRateSource.RATE_NOT_SET, 1, null);
    }

    /** A TBB-customer booking with typed Other Charges, ODA, Rate/KG and FOV. */
    private static CreateShipmentCommand tbbCommand() {
        return with(command(), Map.of("businessCustomerId", TBB_CUSTOMER, "otherCharges", new BigDecimal("50"),
                "odaCharge", new BigDecimal("40"), "ratePerKgOverride", new BigDecimal("9"),
                "insuranceChargeOverride", new BigDecimal("7")));
    }

    private void noCustomerRate() {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new com.courier.shared.exception.CustomerRateNotSetException("Customer rate not set up for Pune."));
        when(freightCalculationService.unpriced(any(), any(), any(), any(), any())).thenReturn(unpricedResult());
    }

    @Test
    @DisplayName("Rate Not Setup: a TBB booking whose customer has no rate is booked at zero charges and flagged")
    void tbbBookingWithoutRateIsFlagged() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbbMode());
        noCustomerRate();

        Shipment created = service.create(tbbCommand());

        assertThat(created.isRateNotSet()).isTrue();
        assertThat(created.getRateNotSetSince()).isNotNull();
        ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> charge =
                ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        var c = charge.getValue();
        assertThat(c.getFreight()).isEqualByComparingTo("0");
        assertThat(c.getOdaCharge()).isEqualByComparingTo("0");
        assertThat(c.getFuelCharge()).isEqualByComparingTo("0");
        assertThat(c.getHandlingCharge()).isEqualByComparingTo("0");
        assertThat(c.getInsuranceCharge()).isEqualByComparingTo("0");
        assertThat(c.getApplicableCharges()).isEqualByComparingTo("0");
        assertThat(c.getRatePerKgOverride()).isNull();
        // The desk's own Other Charges stay: they are not part of any rate.
        assertThat(c.getOtherCharges()).isEqualByComparingTo("50");
    }

    @Test
    @DisplayName("Rate Not Setup: a non-TBB booking with no customer rate is still refused")
    void nonTbbWithoutRateIsRefused() {
        noCustomerRate();

        assertThatThrownBy(() -> service.create(tbbCommand()))
                .isInstanceOf(com.courier.shared.exception.CustomerRateNotSetException.class);
        verify(shipmentRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rate Not Setup: a TBB booking whose rate is found is priced normally, not flagged")
    void tbbWithRateIsNotFlagged() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbbMode());

        Shipment created = service.create(tbbCommand());

        assertThat(created.isRateNotSet()).isFalse();
        assertThat(created.getRateNotSetSince()).isNull();
        verify(freightCalculationService, never()).unpriced(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Rate Not Setup: the booking preview succeeds with zero charges and rateNotSet")
    void previewFlagsRateNotSet() {
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbbMode());
        noCustomerRate();

        ShipmentService.ShipmentPreview preview = service.preview(tbbCommand());

        assertThat(preview.rateNotSet()).isTrue();
        assertThat(preview.charges().charge().getFreight()).isEqualByComparingTo("0");
        assertThat(preview.destinationCityName()).isEqualTo("Pune");
    }

    /** A booked "Rate Not Setup" shipment whose stored charge holds only the desk's Other Charges. */
    private Shipment pendingShipment(ShipmentStatus status) {
        Shipment s = existingShipment(status);
        s.setBusinessCustomerId(TBB_CUSTOMER);
        s.setRateNotSet(true);
        s.setRateNotSetSince(java.time.Instant.parse("2026-12-30T10:00:00Z"));
        when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
        ShipmentCharge stored = ShipmentCharge.builder().freight(BigDecimal.ZERO).odaCharge(BigDecimal.ZERO)
                .otherCharges(new BigDecimal("50")).netAmount(new BigDecimal("59")).gstAmount(new BigDecimal("9"))
                .build();
        stored.setShipmentId(s.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(stored));
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(tbbMode());
        return s;
    }

    private static FreightCalculationResult zonePriced() {
        return new FreightCalculationResult(null, BOOKING_BRANCH, "PUNE", "Pune Hub", UUID.randomUUID(), "PUN",
                "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune", new BigDecimal("5.000"), "Zone A",
                new BigDecimal("40.00"), new BigDecimal("200.00"), true, new BigDecimal("30.00"),
                new BigDecimal("230.00"), "Zone A", new BigDecimal("25.00"));
    }

    @Test
    @DisplayName("Rate Not Setup: once the rate exists the shipment is priced as a fresh TBB booking and unflagged")
    void pendingShipmentGetsItsRate() {
        Shipment s = pendingShipment(ShipmentStatus.DISPATCHED);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced());

        ShipmentService.PendingRateOutcome outcome = service.applyPendingRate(s.getId());

        assertThat(outcome).isEqualTo(ShipmentService.PendingRateOutcome.APPLIED);
        assertThat(s.isRateNotSet()).isFalse();
        assertThat(s.getRateNotSetSince()).isNull();
        ArgumentCaptor<ShipmentCharge> charge = ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("200.00");
        // ODA and the zone extras come in as for a fresh TBB booking, on top of the desk's own 50.
        assertThat(charge.getValue().getOdaCharge()).isEqualByComparingTo("30.00");
        assertThat(charge.getValue().getOtherCharges()).isEqualByComparingTo("75.00");
        verify(shipmentRepository).save(s);
    }

    @Test
    @DisplayName("Rate Not Setup: still no rate leaves the shipment flagged and its charge untouched")
    void pendingShipmentStillWithoutRate() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        noCustomerRate();

        assertThat(service.applyPendingRate(s.getId())).isEqualTo(ShipmentService.PendingRateOutcome.STILL_NO_RATE);
        assertThat(s.isRateNotSet()).isTrue();
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rate Not Setup: a cancelled, invoiced or already priced shipment is never re-rated")
    void pendingShipmentSkipped() {
        Shipment cancelled = pendingShipment(ShipmentStatus.CANCELLED);
        Shipment invoiced = pendingShipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.isOnLiveInvoice(COMPANY, invoiced.getId())).thenReturn(true);
        Shipment priced = pendingShipment(ShipmentStatus.BOOKED);
        priced.setRateNotSet(false);

        assertThat(service.applyPendingRate(cancelled.getId())).isEqualTo(ShipmentService.PendingRateOutcome.SKIPPED);
        assertThat(service.applyPendingRate(invoiced.getId())).isEqualTo(ShipmentService.PendingRateOutcome.SKIPPED);
        assertThat(service.applyPendingRate(priced.getId())).isEqualTo(ShipmentService.PendingRateOutcome.SKIPPED);
        verify(freightCalculationService, never()).calculate(any(), any(), any(), any(), any(), any(), any());
        verify(chargeRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rate Not Setup: editing a pending shipment whose customer still has no rate keeps it pending at zero")
    void editPendingWithoutRate() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        noCustomerRate();

        service.update(s.getId(), with(updateCommand(0L), Map.of("otherCharges", new BigDecimal("50"),
                "odaCharge", new BigDecimal("40"), "ratePerKgOverride", new BigDecimal("9"))));

        assertThat(s.isRateNotSet()).isTrue();
        ArgumentCaptor<ShipmentCharge> charge = ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("0");
        assertThat(charge.getValue().getOdaCharge()).isEqualByComparingTo("0");
        assertThat(charge.getValue().getRatePerKgOverride()).isNull();
    }

    @Test
    @DisplayName("Rate Not Setup: editing a pending shipment once the rate exists prices it with the zone extras and unflags it")
    void editPendingWithRate() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced());

        service.update(s.getId(), with(updateCommand(0L), Map.of("otherCharges", new BigDecimal("50"))));

        assertThat(s.isRateNotSet()).isFalse();
        assertThat(s.getRateNotSetSince()).isNull();
        ArgumentCaptor<ShipmentCharge> charge = ArgumentCaptor.forClass(ShipmentCharge.class);
        verify(chargeRepository).save(charge.capture());
        assertThat(charge.getValue().getFreight()).isEqualByComparingTo("200.00");
        assertThat(charge.getValue().getOtherCharges()).isEqualByComparingTo("75.00");
        assertThat(charge.getValue().getOdaCharge()).isEqualByComparingTo("30.00");
    }

    private static CreateShipmentCommand command() {
        return command("Asha Shah", "221B Baker Street, Pune", "9876543210");
    }

    private static CreateShipmentCommand command(String senderName, String senderAddress, String senderContact) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                senderName, senderAddress, senderContact,
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand commandWithOdaOverride(BigDecimal odaCharge) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care",
                null, odaCharge, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("a typed FOV replaces the calculated one, with GST on the difference only")
    void typedFovReplacesCalculatedFov() throws Exception {
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(freightCalculationResult(new BigDecimal("100.00"), BigDecimal.ZERO));

        service.create(commandWithRatePerKgOverride(null));
        service.create(withInsuranceChargeOverride(commandWithRatePerKgOverride(null), new BigDecimal("7.00")));

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentCharge> captor =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentCharge.class);
        verify(chargeRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        var calculated = captor.getAllValues().get(0);
        var typed = captor.getAllValues().get(1);

        BigDecimal delta = new BigDecimal("7.00").subtract(calculated.getInsuranceCharge());
        assertThat(typed.getInsuranceCharge()).isEqualByComparingTo("7.00");
        assertThat(typed.getGstAmount()).isEqualByComparingTo(
                calculated.getGstAmount().add(delta.multiply(new BigDecimal("0.18"))));
    }

    /** {@code c} with only its typed FOV changed — every other component copied as is. */
    private static CreateShipmentCommand withInsuranceChargeOverride(CreateShipmentCommand c, BigDecimal fov)
            throws Exception {
        var components = CreateShipmentCommand.class.getRecordComponents();
        Object[] args = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            args[i] = "insuranceChargeOverride".equals(components[i].getName())
                    ? fov : components[i].getAccessor().invoke(c);
        }
        return CreateShipmentCommand.class.getDeclaredConstructor(types).newInstance(args);
    }

    private static CreateShipmentCommand commandWithOther(BigDecimal otherCharges, Boolean addCustomerExtras) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care",
                otherCharges, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, addCustomerExtras);
    }

    private static CreateShipmentCommand commandWithRatePerKgOverride(BigDecimal ratePerKgOverride) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care",
                null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, ratePerKgOverride,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand commandWithManualNumber(String manualShipmentNumber) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, manualShipmentNumber, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static UpdateShipmentCommand updateCommand(Long expectedVersion) {
        return updateCommand(expectedVersion, new BigDecimal("1000"), null);
    }

    private static UpdateShipmentCommand updateCommand(Long expectedVersion, BigDecimal declaredValue,
                                                       BigDecimal invoiceValue) {
        return new UpdateShipmentCommand(
                expectedVersion, PICKUP_PINCODE, DELIVERY_PINCODE,
                "Asha Shah", "221B Baker Street, Pune", "9876543210",
                "Rahul Verma (updated)", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), declaredValue, 1, "updated", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, invoiceValue, null, null, null,
                null, null, null, null, null, null, null);
    }

    private static CreateShipmentCommand command(String senderName, String senderAddress, String senderContact,
                                                   boolean crossing, java.util.UUID crossingBranchId) {
        return new CreateShipmentCommand(
                BOOKING_BRANCH, null, PICKUP_PINCODE, DELIVERY_PINCODE,
                senderName, senderAddress, senderContact,
                "Rahul Verma", "12 MG Road, Mumbai", "9876500000",
                SERVICE_TYPE, PACKAGE_TYPE, PAYMENT_MODE,
                null, LocalDate.of(2026, 7, 30), new BigDecimal("1000"), 1, "handle with care", null, null, null,
                List.of(new ShipmentItemCommand("Box", 1, new BigDecimal("5.000"),
                        null, null, null, null, false, false)),
                null, null, null, null, crossing,
                crossingBranchId == null ? null : List.of(crossingBranchId), null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    // ------------------------------------------------------------ vendor audit wallet figures

    private static com.courier.modules.shipment.domain.ShipmentCriteria auditCriteria(LocalDate from, LocalDate to) {
        return new com.courier.modules.shipment.domain.ShipmentCriteria(null, null, null, null, null, null,
                from, to, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("vendor audit rows carry the branch wallet period figures for the booking date range, read through the unguarded path in IST")
    void vendorAuditCarriesWalletFigures() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(s));
        when(paymentModeService.findByIdUnguarded(COMPANY, PAYMENT_MODE)).thenReturn(java.util.Optional.of(paymentMode(true)));
        java.time.ZoneId ist = java.time.ZoneId.of("Asia/Kolkata");
        java.time.Instant from = LocalDate.of(2026, 10, 1).atStartOfDay(ist).toInstant();
        java.time.Instant to = LocalDate.of(2026, 11, 1).atStartOfDay(ist).toInstant();
        when(walletService.periodSummaryUnguarded(COMPANY, BOOKING_BRANCH, from, to)).thenReturn(
                new WalletService.PeriodSummary(new BigDecimal("100.00"), new BigDecimal("250.00"), 3L,
                        new BigDecimal("400.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        new BigDecimal("55.00"), BigDecimal.ZERO));

        var rows = service.vendorAudit(auditCriteria(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)));

        assertThat(rows).hasSize(1);
        var row = rows.get(0);
        assertThat(row.openingBalance()).isEqualByComparingTo("100.00");
        assertThat(row.closingBalance()).isEqualByComparingTo("250.00");
        assertThat(row.rechargeCount()).isEqualTo(3L);
        assertThat(row.rechargeAmount()).isEqualByComparingTo("400.00");
        assertThat(row.drsChargeCredited()).isEqualByComparingTo("55.00");
        assertThat(row.totalBookedOrderCount()).isEqualTo(1L);
    }

    @Test
    @DisplayName("vendor audit wallet figures are null, rows still returned, when the criteria has no booking date range")
    void vendorAuditWithoutDateRangeHasNullWalletFigures() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(s));
        when(paymentModeService.findByIdUnguarded(COMPANY, PAYMENT_MODE)).thenReturn(java.util.Optional.of(paymentMode(true)));

        var rows = service.vendorAudit(auditCriteria(null, null));

        assertThat(rows).hasSize(1);
        var row = rows.get(0);
        assertThat(row.openingBalance()).isNull();
        assertThat(row.closingBalance()).isNull();
        assertThat(row.rechargeCount()).isNull();
        assertThat(row.rechargeAmount()).isNull();
        assertThat(row.drsChargeCredited()).isNull();
        assertThat(row.totalBookedOrderCount()).isEqualTo(1L);
        verify(walletService, never()).periodSummaryUnguarded(any(), any(), any(), any());
    }

    @Test
    @DisplayName("vendorAuditUnguarded works with no logged-in user (scheduler thread) and uses only unguarded lookups")
    void vendorAuditUnguardedNeedsNoSignedInUser() {
        SecurityContextHolder.clearContext();
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(s));
        when(paymentModeService.findByIdUnguarded(COMPANY, PAYMENT_MODE)).thenReturn(java.util.Optional.of(paymentMode(true)));

        var rows = service.vendorAuditUnguarded(auditCriteria(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31)));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).totalBookedOrderCount()).isEqualTo(1L);
        verify(paymentModeService, never()).getById(any());
        verify(branchService, never()).drsChargePerQtyOf(any());
        verify(userService, never()).getCurrent();
    }

    @Test
    @DisplayName("vendorAuditUnguarded is never narrowed to a branch-bound caller's own branch")
    void vendorAuditUnguardedIgnoresCallerBranchScope() {
        signedIn(Roles.BRANCH_MANAGER);
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(s));
        when(paymentModeService.findByIdUnguarded(COMPANY, PAYMENT_MODE)).thenReturn(java.util.Optional.of(paymentMode(true)));

        service.vendorAuditUnguarded(auditCriteria(null, null));

        verify(userService, never()).getCurrent();
    }

    @Test
    @DisplayName("vendor audit still returns rows when a shipment's payment mode no longer exists")
    void vendorAuditToleratesRemovedPaymentMode() {
        Shipment s = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(s));
        when(paymentModeService.findByIdUnguarded(COMPANY, PAYMENT_MODE)).thenReturn(java.util.Optional.empty());

        var rows = service.vendorAudit(auditCriteria(null, null));

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).totalBookedOrderCount()).isEqualTo(1L);
        assertThat(rows.get(0).paidOrderCount()).isZero();
        assertThat(rows.get(0).topayOrderCount()).isZero();
    }

    @Test
    @DisplayName("a parent-customer filter searches the parent's whole group and keeps a branch user's scope")
    void searchByParentCustomerKeepsBranchScope() {
        signedIn(Roles.BRANCH_MANAGER);
        UUID parent = UUID.randomUUID();
        when(customerService.groupIds(parent)).thenReturn(List.of(parent, UUID.randomUUID()));
        com.courier.modules.company.domain.User me = org.mockito.Mockito.mock(com.courier.modules.company.domain.User.class);
        when(me.getBranchId()).thenReturn(UUID.randomUUID());
        when(userService.getCurrent()).thenReturn(me);
        when(shipmentRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class)))
                .thenReturn(org.springframework.data.domain.Page.empty());
        ShipmentCriteria criteria = ShipmentCriteria.none().withParentCustomer(parent);

        service.search(criteria, org.springframework.data.domain.PageRequest.of(0, 20));

        verify(customerService).groupIds(parent);
        verify(userService).getCurrent();
    }

    @Test
    @DisplayName("bulk tracking with a parent customer leaves out shipments of other customers")
    void bulkTrackWithinParentGroup() {
        UUID parent = UUID.randomUUID();
        UUID child = UUID.randomUUID();
        Shipment ours = existingShipment(ShipmentStatus.BOOKED);
        ours.setBusinessCustomerId(child);
        Shipment theirs = existingShipment(ShipmentStatus.BOOKED);
        theirs.setBusinessCustomerId(UUID.randomUUID());
        Shipment walkIn = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(any(), any()))
                .thenReturn(List.of(ours, theirs, walkIn));
        when(customerService.groupIds(parent)).thenReturn(List.of(parent, child));

        assertThat(service.bulkTrack(List.of("A", "B", "C"), parent)).containsExactly(ours);
        assertThat(service.bulkTrack(List.of("A", "B", "C"), null)).hasSize(3);
    }

    // ------------------------------------------------ minimum chargeable weight per business customer

    private static final UUID MIN_CUSTOMER = UUID.randomUUID();

    /** The business customer with its own minimum chargeable weight (null = none set). */
    private void customerMinimum(String kg) {
        when(customerService.getById(MIN_CUSTOMER)).thenReturn(
                com.courier.modules.customer.domain.Customer.builder()
                        .minChargeableWeightKg(kg == null ? null : new BigDecimal(kg)).build());
    }

    private static CreateShipmentCommand customerBooking(String itemKg) {
        return with(command(), Map.of("businessCustomerId", MIN_CUSTOMER,
                "items", List.of(new ShipmentItemCommand("Box", 1, new BigDecimal(itemKg),
                        null, null, null, null, false, false))));
    }

    private BigDecimal engineMinimum() {
        ArgumentCaptor<com.courier.modules.pricing.application.command.PricingCommand> c =
                ArgumentCaptor.forClass(com.courier.modules.pricing.application.command.PricingCommand.class);
        verify(pricingEngine, org.mockito.Mockito.atLeastOnce()).calculate(c.capture());
        return c.getValue().minimumChargeableWeight();
    }

    /** 2 boxes of 60 x 50 x 45 cm (135000 cm3 each), 1 kg actual. */
    private Shipment bookTwoBoxes(UUID customerId) {
        Map<String, Object> changes = new java.util.HashMap<>();
        changes.put("businessCustomerId", customerId);
        changes.put("items", List.of(new ShipmentItemCommand("Box", 2, new BigDecimal("1.000"),
                new BigDecimal("60"), new BigDecimal("50"), new BigDecimal("45"), null, false, false)));
        return service.create(with(command(), changes));
    }

    @ParameterizedTest(name = "customer CFT {0} -> {1} kg")
    @CsvSource(value = {"NULL, 60.000", "7, 70.000", "8.5, 85.000"}, nullValues = "NULL")
    @DisplayName("business customer volume = L x B x H / 27000 x CFT x boxes, CFT 6 when it has none of its own")
    void customerVolumeUsesItsCft(String cft, String kg) {
        when(customerService.getById(MIN_CUSTOMER)).thenReturn(
                com.courier.modules.customer.domain.Customer.builder()
                        .cft(cft == null ? null : new BigDecimal(cft)).build());

        Shipment created = bookTwoBoxes(MIN_CUSTOMER);

        assertThat(created.getVolumetricWeight()).isEqualByComparingTo(kg);
        assertThat(created.getChargeableWeight()).isEqualByComparingTo(kg);
    }

    @Test
    @DisplayName("a booking without a business customer keeps the standard L x B x H / 5000")
    void walkInVolumeKeepsStandardDivisor() {
        assertThat(bookTwoBoxes(null).getVolumetricWeight()).isEqualByComparingTo("54.000");
    }

    @Test
    @DisplayName("customer minimum 5 kg replaces the company's 15 kg: an 8 kg booking prices at 8 kg")
    void customerMinimumLowerThanCompany() {
        customerMinimum("5.000");

        Shipment created = service.create(customerBooking("8.000"));

        assertThat(created.getChargeableWeight()).isEqualByComparingTo("8.000");
        assertThat(engineMinimum()).isEqualByComparingTo("5.000");
        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("8.000")) == 0),
                any(), any(), any());
    }

    @Test
    @DisplayName("customer minimum 5 kg: a 3 kg booking prices at 5 kg")
    void customerMinimumFloorsLighterBooking() {
        customerMinimum("5.000");

        assertThat(service.create(customerBooking("3.000")).getChargeableWeight()).isEqualByComparingTo("5.000");
    }

    @Test
    @DisplayName("customer minimum 25 kg replaces the company's 15 kg: a 16 kg booking prices at 25 kg")
    void customerMinimumHigherThanCompany() {
        customerMinimum("25.000");

        Shipment created = service.create(customerBooking("16.000"));

        assertThat(created.getChargeableWeight()).isEqualByComparingTo("25.000");
        assertThat(engineMinimum()).isEqualByComparingTo("25.000");
    }

    @Test
    @DisplayName("a business customer with no minimum set keeps the company's 15 kg")
    void customerWithoutMinimumKeepsCompanyFloor() {
        customerMinimum(null);

        assertThat(service.create(customerBooking("8.000")).getChargeableWeight()).isEqualByComparingTo("15.000");
        assertThat(engineMinimum()).isEqualByComparingTo("15.000");
    }

    @Test
    @DisplayName("no business customer: the company's 15 kg applies and no customer is loaded")
    void noBusinessCustomerKeepsCompanyFloor() {
        Shipment created = service.create(command());

        assertThat(created.getChargeableWeight()).isEqualByComparingTo("15.000");
        verify(customerService, never()).getById(any());
    }

    @Test
    @DisplayName("the booking preview shows the same chargeable weight as the saved booking")
    void previewEqualsSavedWithCustomerMinimum() {
        customerMinimum("5.000");

        ShipmentService.ShipmentPreview preview = service.preview(customerBooking("8.000"));
        assertThat(engineMinimum()).isEqualByComparingTo("5.000");
        Shipment created = service.create(customerBooking("8.000"));

        assertThat(preview.chargeableWeight()).isEqualByComparingTo("8.000");
        assertThat(preview.chargeableWeight()).isEqualByComparingTo(created.getChargeableWeight());
    }

    @Test
    @DisplayName("editing a business customer's booking uses the customer's minimum")
    void editUsesCustomerMinimum() {
        customerMinimum("5.000");
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setBusinessCustomerId(MIN_CUSTOMER);
        existing.setChargeableWeight(new BigDecimal("15.000"));
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());

        Shipment updated = service.update(existing.getId(), updateCommand(0L));

        // updateCommand() carries one 5 kg item: priced at 5 kg, not the company's 15 kg.
        assertThat(updated.getChargeableWeight()).isEqualByComparingTo("5.000");
        assertThat(engineMinimum()).isEqualByComparingTo("5.000");
    }

    @Test
    @DisplayName("an admin weight edit (weight / Rate per kg) uses the customer's minimum")
    void weightEditUsesCustomerMinimum() {
        customerMinimum("5.000");
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setBusinessCustomerId(MIN_CUSTOMER);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(stored));

        service.previewRatePerKg(existing.getId(), null, new BigDecimal("8"));

        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("8.000")) == 0),
                any(), any(), any());
        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("8.000");
        assertThat(engineCommand().minimumChargeableWeight()).isLessThanOrEqualTo(new BigDecimal("8.000"));
    }

    @Test
    @DisplayName("a weight edit below a raised customer minimum (25 kg) prices at 25 kg")
    void weightEditFloorsAtRaisedCustomerMinimum() {
        customerMinimum("25.000");
        Shipment existing = storedCustomerShipment("15.000");

        service.previewRatePerKg(existing.getId(), null, new BigDecimal("8"));

        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("25.000")) == 0),
                any(), any(), any());
        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("25.000");
    }

    /** A booked shipment of MIN_CUSTOMER whose stored chargeable weight is {@code kg}. */
    private Shipment storedCustomerShipment(String kg) {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        existing.setBusinessCustomerId(MIN_CUSTOMER);
        existing.setChargeableWeight(new BigDecimal(kg));
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        stored.setShipmentId(existing.getId());
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(stored));
        return existing;
    }

    private com.courier.modules.pricing.application.command.PricingCommand engineCommand() {
        ArgumentCaptor<com.courier.modules.pricing.application.command.PricingCommand> c =
                ArgumentCaptor.forClass(com.courier.modules.pricing.application.command.PricingCommand.class);
        verify(pricingEngine, org.mockito.Mockito.atLeastOnce()).calculate(c.capture());
        return c.getValue();
    }

    @Test
    @DisplayName("a shipment's minimum chargeable weight: its customer's own, else the company's")
    void minimumChargeableWeightOfShipment() {
        customerMinimum("5.000");
        Shipment withCustomer = existingShipment(ShipmentStatus.BOOKED);
        withCustomer.setBusinessCustomerId(MIN_CUSTOMER);
        assertThat(service.minimumChargeableWeight(withCustomer)).isEqualByComparingTo("5.000");

        assertThat(service.minimumChargeableWeight(existingShipment(ShipmentStatus.BOOKED)))
                .isEqualByComparingTo("15.000");
    }

    @Test
    @DisplayName("a Rate/KG-only recalculation keeps the stored 15 kg after the customer minimum was raised to 25 kg")
    void storedWeightRecalculationIsNotRefloored() {
        customerMinimum("25.000");
        Shipment existing = storedCustomerShipment("15.000");

        service.previewRatePerKg(existing.getId(), new BigDecimal("30"), null);

        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("15.000")) == 0),
                any(), any(), any());
        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("15.000");
        assertThat(engineCommand().minimumChargeableWeight()).isLessThanOrEqualTo(new BigDecimal("15.000"));
    }

    @Test
    @DisplayName("a payment-mode switch keeps the stored 15 kg after the customer minimum was raised to 25 kg")
    void paymentModeSwitchIsNotRefloored() {
        customerMinimum("25.000");
        Shipment existing = storedCustomerShipment("15.000");
        PaymentMode current = paymentMode(false);
        current.setId(PAYMENT_MODE);
        PaymentMode paid = paymentMode(true);
        paid.setId(UUID.randomUUID());
        when(paymentModeService.getById(PAYMENT_MODE)).thenReturn(current);
        when(paymentModeService.search(any(), any())).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(current, paid)));
        when(walletService.walletNotApplicable(any())).thenReturn(true);

        service.paymentModeChangeOptions(existing.getId());

        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("15.000");
        assertThat(engineCommand().minimumChargeableWeight()).isLessThanOrEqualTo(new BigDecimal("15.000"));
    }

    @Test
    @DisplayName("edit and weight edit of a shipment with no business customer keep the company's 15 kg")
    void noCustomerEditKeepsCompanyFloor() {
        Shipment existing = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(chargeRepository.findByShipmentIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.empty());

        assertThat(service.update(existing.getId(), updateCommand(0L)).getChargeableWeight())
                .isEqualByComparingTo("15.000");

        Shipment other = existingShipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(other.getId(), COMPANY)).thenReturn(Optional.of(other));
        ShipmentCharge stored = ShipmentCharge.builder().netAmount(new BigDecimal("136.00"))
                .gstAmount(BigDecimal.ZERO).build();
        when(chargeRepository.findByShipmentIdWithinCompany(other.getId(), COMPANY)).thenReturn(Optional.of(stored));
        org.mockito.Mockito.clearInvocations(freightCalculationService);
        service.previewRatePerKg(other.getId(), null, new BigDecimal("8"));
        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("15.000")) == 0),
                any(), any(), any());
        verify(customerService, never()).getById(any());
    }

    @Test
    @DisplayName("Rate Not Setup re-rate prices with the customer's minimum, not the company's")
    void reRateUsesCustomerMinimum() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        s.setBusinessCustomerId(MIN_CUSTOMER);
        customerMinimum("5.000");
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced());

        assertThat(service.applyPendingRate(s.getId())).isEqualTo(ShipmentService.PendingRateOutcome.APPLIED);
        // The stored weight was floored at booking: the engine must not floor it again.
        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("5.000");
        assertThat(engineCommand().minimumChargeableWeight()).isLessThanOrEqualTo(new BigDecimal("5.000"));
    }

    @Test
    @DisplayName("Rate Not Setup re-rate keeps the stored 15 kg after the customer minimum was raised to 25 kg")
    void reRateIsNotRefloored() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        s.setBusinessCustomerId(MIN_CUSTOMER);
        s.setChargeableWeight(new BigDecimal("15.000"));
        customerMinimum("25.000");
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced());

        service.applyPendingRate(s.getId());

        verify(freightCalculationService).calculate(any(), any(), any(),
                org.mockito.ArgumentMatchers.argThat(w -> w.compareTo(new BigDecimal("15.000")) == 0),
                any(), any(), any());
        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("15.000");
        assertThat(engineCommand().minimumChargeableWeight()).isLessThanOrEqualTo(new BigDecimal("15.000"));
    }

    @Test
    @DisplayName("Rate Not Setup re-rate for a customer with no minimum keeps the stored (company-floored) weight")
    void reRateWithoutCustomerMinimumKeepsStoredWeight() {
        Shipment s = pendingShipment(ShipmentStatus.BOOKED);
        s.setChargeableWeight(new BigDecimal("15.000"));
        when(customerService.getById(TBB_CUSTOMER)).thenReturn(
                com.courier.modules.customer.domain.Customer.builder().build());
        when(freightCalculationService.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(zonePriced());

        service.applyPendingRate(s.getId());

        assertThat(engineCommand().actualWeight()).isEqualByComparingTo("15.000");
    }

    private static Shipment existingShipment(ShipmentStatus status) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("SHP2607300000001")
                .trackingNumber("AWB2607300000001")
                .bookingDate(LocalDate.of(2026, 7, 30))
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(DELIVERY_BRANCH)
                .pickupPincode(PICKUP_PINCODE)
                .deliveryPincode(DELIVERY_PINCODE)
                .senderName("Asha Shah")
                .senderAddress("221B Baker Street, Pune")
                .senderContact("9876543210")
                .receiverName("Rahul Verma")
                .receiverAddress("12 MG Road, Mumbai")
                .receiverContact("9876500000")
                .serviceTypeId(SERVICE_TYPE)
                .packageTypeId(PACKAGE_TYPE)
                .paymentModeId(PAYMENT_MODE)
                .actualWeight(new BigDecimal("5.000"))
                .volumetricWeight(BigDecimal.ZERO)
                .chargeableWeight(new BigDecimal("5.000"))
                .numberOfPackages(1)
                .status(status)
                .build();
        shipment.setId(UUID.randomUUID());
        shipment.setCompanyId(COMPANY);
        shipment.setVersion(0L);
        return shipment;
    }

    private static com.courier.modules.shipment.domain.ShipmentCharge charge(
            UUID shipmentId, String commissionOnBasicFreight, String branchCommissionOnOtherAmount) {
        return com.courier.modules.shipment.domain.ShipmentCharge.builder()
                .shipmentId(shipmentId)
                .commissionOnBasicFreight(new BigDecimal(commissionOnBasicFreight))
                .branchCommissionOnOtherAmount(new BigDecimal(branchCommissionOnOtherAmount))
                .build();
    }

    private static ServiceType serviceType(int deliveryDays) {
        ServiceType serviceType = new ServiceType();
        serviceType.setCode("STD");
        serviceType.setDeliveryDays(deliveryDays);
        return serviceType;
    }

    private static PackageType packageType(BigDecimal maxWeightKg) {
        PackageType packageType = new PackageType();
        packageType.setCode("BOX");
        packageType.setMaxWeightKg(maxWeightKg);
        return packageType;
    }

    private static PaymentMode paymentMode(boolean collectAtBooking) {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode(collectAtBooking ? "PAID" : "TO_PAY");
        paymentMode.setCollectAtBooking(collectAtBooking);
        paymentMode.setCollectAtDelivery(!collectAtBooking);
        return paymentMode;
    }

    private static PricingResult pricingResult(BigDecimal netAmount) {
        return pricingResult(new BigDecimal("100.00"), netAmount);
    }

    private static PricingResult pricingResult(BigDecimal freight, BigDecimal netAmount) {
        Route route = mock(Route.class);
        when(route.getId()).thenReturn(UUID.randomUUID());
        when(route.getCode()).thenReturn("PNQ_BOM");
        Rate rate = mock(Rate.class);
        when(rate.getId()).thenReturn(UUID.randomUUID());
        when(rate.getRateCode()).thenReturn("RATE-PNQ-BOM-STD");

        return new PricingResult(route, rate, new BigDecimal("5.000"), BigDecimal.ZERO,
                new BigDecimal("5.000"), freight, new BigDecimal("10.00"),
                new BigDecimal("5.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(),
                new BigDecimal("20.70"), BigDecimal.ZERO, new BigDecimal("0.30"), netAmount, null);
    }

    private static FreightCalculationResult freightCalculationResult(BigDecimal baseFreight, BigDecimal odaCharge) {
        boolean odaApplicable = odaCharge.signum() > 0;
        return new FreightCalculationResult(UUID.randomUUID(), BOOKING_BRANCH, "PUNE", "Pune Hub",
                UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), DELIVERY_PINCODE, "Pune",
                new BigDecimal("5.000"), "1-15 KG", new BigDecimal("20.00"), baseFreight, odaApplicable, odaCharge,
                baseFreight.add(odaCharge));
    }
}
