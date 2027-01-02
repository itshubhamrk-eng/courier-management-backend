package com.courier.modules.shipment.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.BranchShipmentSequenceRepository;
import com.courier.modules.shipment.domain.ReleasedShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shipment Movement's own four steps (the shipment-side half of Dispatch, In
 * Scan, Out For Delivery, Deliver) — booking/pricing collaborators are unused here and
 * left un-stubbed (lenient), the same style {@code ShipmentServiceImplTest} uses for its
 * own cancel/update-only tests. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ShipmentMovementServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BOOKING_BRANCH = UUID.randomUUID();
    private static final UUID DELIVERY_BRANCH = UUID.randomUUID();
    private static final UUID CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID SECOND_CROSSING_BRANCH = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();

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
    @Mock private ServiceTypeService serviceTypeService;
    @Mock private PackageTypeService packageTypeService;
    @Mock private PaymentModeService paymentModeService;
    @Mock private RateService rateService;
    @Mock private RouteService routeService;
    @Mock private PricingEngine pricingEngine;
    @Mock private WalletService walletService;
    @Mock private UserService userService;
    @Mock private BranchService branchService;
    @Mock private com.courier.modules.customer.application.CustomerService customerService;
    @Mock private com.courier.modules.crossing.application.CrossingService crossingService;
    @Mock private com.courier.modules.support.application.TicketService ticketService;
    @Mock private com.courier.modules.support.application.TicketCategoryService ticketCategoryService;
    @Mock private com.courier.modules.ewaybill.application.EwayBillService ewayBillService;
    @Mock private com.courier.modules.districtfreight.application.FreightCalculationService freightCalculationService;
    @Mock private com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;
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
                userService, branchService, org.mockito.Mockito.mock(com.courier.modules.shipment.domain.BranchLookupPort.class), customerService, crossingService, ticketService, ticketCategoryService,
                ewayBillService, freightCalculationService,
                applicableChargesCalculator, auditService, eventPublisher, fileStoragePort,
                shipmentAssetRepository, deliveryDispatchOtpRepository, passwordEncoder, companySettingsService,
                communicationSettingService, smsProvider, objectMapper,
                invoiceRepository, gstStateLookup,
                org.mockito.Mockito.mock(com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort.class));
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        when(companySettingsService.get()).thenReturn(
                com.courier.modules.company.domain.CompanySettings.builder().build());
        when(shipmentRepository.save(any(Shipment.class))).thenAnswer(inv -> inv.getArgument(0));
        // Default: collect-at-booking, so scanOneIn's finalDestination branch (which now
        // unconditionally reads the payment mode) doesn't publish ToPayReceivedAtDeliveryBranch
        // for tests that don't care about payment mode at all. Overridden per test below.
        when(paymentModeService.getById(any())).thenReturn(paymentMode(true));
        // Collect-at-booking now also fetches the charge and checks instantCommission at
        // scanOneIn's finalDestination — harmless defaults (no commission, since
        // instantCommission is off) for tests that don't care about commission at all.
        // Overridden per test below.
        when(chargeRepository.findByShipmentIdWithinCompany(any(), any()))
                .thenReturn(Optional.of(ShipmentCharge.builder().build()));
        when(branchService.getById(any())).thenReturn(Branch.builder().branchCode("PUNE").build());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // -------------------------------------------------------------------- attachToManifest

    @Test
    @DisplayName("attachToManifest refuses a shipment that is not BOOKED")
    void attachRefusesNotBooked() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("BOOKED");
    }

    @Test
    @DisplayName("attachToManifest refuses a shipment travelling a different lane")
    void attachRefusesDifferentLane() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, UUID.randomUUID(), DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different lane");
    }

    @Test
    @DisplayName("attachToManifest moves a BOOKED shipment on the right lane to MANIFEST_CREATED")
    void attachHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getManifestId()).isEqualTo(MANIFEST);
    }

    @Test
    @DisplayName("attachToManifest matches a freshly booked shipment by destination city "
            + "when Load Sheet hasn't assigned it a delivery branch yet")
    void attachMatchesByDestinationCityWhenUnassigned() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Pune");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, "Pune");

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("hub transfer attaches an unassigned shipment with no destination city, "
            + "whatever its own city, and sets only the next stop")
    void attachHubTransferNeedsNoDestinationCity() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null, true);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getDeliveryBranchId()).isNull();
    }

    @Test
    @DisplayName("attachToManifest refuses an unassigned shipment going to a different city")
    void attachRefusesWrongDestinationCity() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, "Pune"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Pune");
    }

    @Test
    @DisplayName("attachToManifest sends an unassigned shipment straight to the chosen branch "
            + "when the manifest names no destination city")
    void attachWithNoDestinationCityAssignsChosenBranch() {
        Shipment shipment = shipment(ShipmentStatus.BOOKED);
        shipment.setDeliveryBranchId(null);
        shipment.setNextLocationId(null);
        shipment.setToCity("Mumbai");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
        assertThat(result.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(result.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("attachToManifest accepts a READY_FOR_MANIFEST shipment for its second leg, "
            + "matched on current/next location rather than its fixed booking/delivery branch")
    void attachAcceptsSecondLegAfterCrossingHop() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.MANIFEST_CREATED);
    }

    @Test
    @DisplayName("attachToManifest records the history at the branch the shipment is leaving, "
            + "not the branch it was booked at")
    void attachRecordsHistoryAtCurrentBranch() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);

        org.mockito.ArgumentCaptor<com.courier.modules.shipment.domain.ShipmentStatusHistory> history =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentStatusHistory.class);
        verify(historyRepository).save(history.capture());
        assertThat(history.getValue().getBranchId()).isEqualTo(CROSSING_BRANCH);
    }

    @Test
    @DisplayName("attachToManifest still refuses a second-leg shipment on the wrong lane")
    void attachRefusesSecondLegWrongLane() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.attachToManifest(
                shipment.getId(), MANIFEST, BOOKING_BRANCH, DELIVERY_BRANCH, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different lane");
    }

    @Test
    @DisplayName("detachFromManifest reverts a shipment past its first crossing hop to "
            + "READY_FOR_MANIFEST, not BOOKED")
    void detachRevertsToReadyForManifestPastFirstHop() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(result.getManifestId()).isNull();
    }

    @Test
    @DisplayName("detachFromManifest still reverts a first-leg shipment to BOOKED")
    void detachRevertsToBookedOnFirstLeg() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        Shipment result = service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(result.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("a shipment taken off the manifest that routed it can go anywhere again")
    void detachUndoesTheRoutingTheManifestSet() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(null);
        shipment.setDeliveryBranchId(null);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);
        assertThat(shipment.getDeliveryBranchId()).isEqualTo(DELIVERY_BRANCH);

        service.detachFromManifest(shipment.getId(), MANIFEST);
        assertThat(shipment.getDeliveryBranchId()).isNull();
        assertThat(shipment.getNextLocationId()).isNull();
        assertThat(shipment.getRoutedByManifestId()).isNull();
    }

    @Test
    @DisplayName("a stop the shipment already had survives being taken off a manifest")
    void detachKeepsAStopItAlreadyHad() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(DELIVERY_BRANCH);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);
        service.detachFromManifest(shipment.getId(), MANIFEST);

        assertThat(shipment.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("undoDispatch brings a shipment back to its hub, free to go to another branch")
    void undoDispatchFreesTheShipment() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        shipment.setCurrentLocationId(CROSSING_BRANCH);
        shipment.setNextLocationId(null);
        shipment.setDeliveryBranchId(null);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        service.attachToManifest(shipment.getId(), MANIFEST, CROSSING_BRANCH, DELIVERY_BRANCH, null);
        shipment.transitionTo(ShipmentStatus.DISPATCHED);

        service.undoDispatch(shipment.getId(), MANIFEST, "Wrong branch");

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getManifestId()).isNull();
        assertThat(shipment.getDeliveryBranchId()).isNull();
        assertThat(shipment.getNextLocationId()).isNull();
        // The right branch accepts it now.
        UUID rightBranch = UUID.randomUUID();
        service.attachToManifest(shipment.getId(), UUID.randomUUID(), CROSSING_BRANCH, rightBranch, null);
        assertThat(shipment.getDeliveryBranchId()).isEqualTo(rightBranch);
    }

    @Test
    @DisplayName("undoDispatch keeps the reason and never writes a hub-receive history row")
    void undoDispatchHistory() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setManifestId(MANIFEST);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));

        service.undoDispatch(shipment.getId(), MANIFEST, "Wrong branch");

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.BOOKED);
        var rows = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentStatusHistory.class);
        verify(historyRepository, org.mockito.Mockito.times(2)).save(rows.capture());
        assertThat(rows.getAllValues()).extracting(h -> h.getPreviousStatus() + ">" + h.getStatus())
                .containsExactly("DISPATCHED>MANIFEST_CREATED", "MANIFEST_CREATED>BOOKED");
        assertThat(rows.getAllValues().get(0).getRemarks()).contains("Wrong branch");
    }

    @Test
    @DisplayName("undoDispatch refuses a shipment that is not in transit on that manifest")
    void undoDispatchRefusesOthers() {
        Shipment received = shipment(ShipmentStatus.IN_SCAN);
        received.setManifestId(MANIFEST);
        Shipment elsewhere = shipment(ShipmentStatus.DISPATCHED);
        elsewhere.setManifestId(UUID.randomUUID());
        for (Shipment s : List.of(received, elsewhere)) {
            when(shipmentRepository.findByIdWithinCompany(s.getId(), COMPANY)).thenReturn(Optional.of(s));
            ShipmentStatus before = s.getStatus();
            assertThatThrownBy(() -> service.undoDispatch(s.getId(), MANIFEST, "Wrong branch"))
                    .isInstanceOf(BusinessRuleException.class);
            assertThat(s.getStatus()).isEqualTo(before);
        }
    }

    // -------------------------------------------------------------------- inScan

    @Test
    @DisplayName("inScan refuses a shipment that is not DISPATCHED")
    void inScanRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("inScan refuses when the receiving branch does not match the shipment's delivery branch")
    void inScanRefusesWrongBranch() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(UUID.randomUUID(), List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("inScan moves a DISPATCHED shipment received at its own delivery branch to IN_SCAN")
    void inScanHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("inScan resolves a label's package id (AWB-002) to its shipment when within numberOfPackages")
    void inScanAcceptsPackageId() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 3);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb + "-002"))
                .thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb + "-002"), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("inScan accepts a shipment number (consignment-note QR) as well as the AWB")
    void inScanAcceptsShipmentNumber() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, shipment.getShipmentNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(" " + shipment.getShipmentNumber() + " "),
                null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("tracking lookup finds a shipment by shipment number; an AWB match wins")
    void trackingLookupByShipmentNumber() {
        Shipment byNumber = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, byNumber.getShipmentNumber()))
                .thenReturn(Optional.of(byNumber));
        assertThat(service.getByTrackingNumber(byNumber.getShipmentNumber())).isSameAs(byNumber);

        Shipment byAwb = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, byAwb.getTrackingNumber()))
                .thenReturn(Optional.of(byAwb));
        assertThat(service.getByTrackingNumber(byAwb.getTrackingNumber())).isSameAs(byAwb);
        verify(shipmentRepository, never()).findByCompanyIdAndShipmentNumber(COMPANY, byAwb.getTrackingNumber());
    }

    @Test
    @DisplayName("inScan resolves a label that carries the shipment number (SHP-002) within numberOfPackages")
    void inScanAcceptsShipmentNumberPackageId() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 3);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, shipment.getShipmentNumber()))
                .thenReturn(Optional.of(shipment));

        assertThat(service.getByTrackingNumber(shipment.getShipmentNumber() + "-003")).isSameAs(shipment);
        assertThat(service.inScan(DELIVERY_BRANCH, List.of(shipment.getShipmentNumber() + "-004"), null, null, null, null)
                .failureCount()).isEqualTo(1);
        assertThat(service.inScan(DELIVERY_BRANCH, List.of(shipment.getShipmentNumber() + "-002"), null, null, null, null)
                .successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("a number that is itself a shipment number wins over reading it as a package label")
    void wholeShipmentNumberWinsOverPackageLabel() {
        Shipment whole = shipment(ShipmentStatus.BOOKED);
        Shipment other = shipment(ShipmentStatus.BOOKED);
        when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "PUN-26-103")).thenReturn(Optional.of(whole));
        org.mockito.Mockito.lenient().when(shipmentRepository.findByCompanyIdAndShipmentNumber(COMPANY, "PUN-26"))
                .thenReturn(Optional.of(other));

        assertThat(service.getByTrackingNumber("PUN-26-103")).isSameAs(whole);
    }

    @Test
    @DisplayName("inScan rejects a package id beyond the shipment's numberOfPackages")
    void inScanRejectsOutOfRangePackageId() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb + "-002"))
                .thenReturn(Optional.empty());
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb + "-002"), null, null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
    }

    @Test
    @DisplayName("inScan records the caller's remark on the status-history row and the photo as "
            + "an IN_SCAN ShipmentAsset when both are supplied")
    void inScanRecordsRemarkAndPhoto() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null,
                "box damaged, seal broken", "https://x/in-scan.png");

        assertThat(result.successCount()).isEqualTo(1);
        var historyCaptor = org.mockito.ArgumentCaptor.forClass(com.courier.modules.shipment.domain.ShipmentStatusHistory.class);
        verify(historyRepository).save(historyCaptor.capture());
        assertThat(historyCaptor.getValue().getRemarks()).isEqualTo("box damaged, seal broken");

        var assetCaptor = org.mockito.ArgumentCaptor.forClass(ShipmentAsset.class);
        verify(shipmentAssetRepository).save(assetCaptor.capture());
        assertThat(assetCaptor.getValue().getAssetType()).isEqualTo(ShipmentAssetType.IN_SCAN);
        assertThat(assetCaptor.getValue().getKind()).isEqualTo("PHOTO");
        assertThat(assetCaptor.getValue().getAssetUrl()).isEqualTo("https://x/in-scan.png");
    }

    @Test
    @DisplayName("inScan at a crossing hub (not the final delivery branch) moves the shipment "
            + "to READY_FOR_MANIFEST, not IN_SCAN, and advances nextLocationId")
    void inScanAtCrossingHubAdvancesRoute() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH))
                .thenReturn(Optional.of(SECOND_CROSSING_BRANCH));

        var result = service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getCurrentLocationId()).isEqualTo(CROSSING_BRANCH);
        assertThat(shipment.getNextLocationId()).isEqualTo(SECOND_CROSSING_BRANCH);
    }

    @Test
    @DisplayName("inScan auto-raises a shortage ticket when the operator names shipments that were "
            + "not physically received, and reports the ticket number back")
    void inScanRaisesShortageTicketForMissing() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(ticketCategoryService.listCategories()).thenReturn(List.of(
                com.courier.modules.support.domain.TicketCategory.builder().name("Shipment Issue").active(true).build()));
        com.courier.modules.support.domain.Ticket ticket =
                com.courier.modules.support.domain.Ticket.builder().ticketNumber("TKT-000042").build();
        when(ticketService.create(any())).thenReturn(ticket);

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), "MFT-000001",
                List.of("AWB-MISSING-1", "AWB-MISSING-2"), null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.shortageTicketNumber()).isEqualTo("TKT-000042");
        verify(ticketService).create(any());
    }

    @Test
    @DisplayName("package in-scan: a shipment with every package label scanned is received")
    void packageInScanReceivesAFullyScannedShipment() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 2);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb)).thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb), "MFT-000001", List.of(), null, null,
                List.of(awb + "-001", awb + "-002"));

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.shortageTicketNumber()).isNull();
        verify(ticketService, never()).create(any());
    }

    @Test
    @DisplayName("package in-scan: a shipment with packages unscanned stays pending and goes on the "
            + "shortage ticket with its scanned count")
    void packageInScanReportsAPartlyScannedShipment() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 3);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb)).thenReturn(Optional.of(shipment));
        when(shipmentRepository.findAllByCompanyIdAndTrackingNumberIn(COMPANY, List.of(awb))).thenReturn(List.of(shipment));
        when(ticketCategoryService.listCategories()).thenReturn(List.of(
                com.courier.modules.support.domain.TicketCategory.builder().name("Shipment Issue").active(true).build()));
        when(ticketService.create(any())).thenReturn(
                com.courier.modules.support.domain.Ticket.builder().ticketNumber("TKT-000043").build());

        var result = service.inScan(DELIVERY_BRANCH, List.of(awb), "MFT-000001", List.of(), null, null,
                List.of(awb + "-001", awb + "-002"));

        assertThat(result.successCount()).isZero();
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.DISPATCHED);
        assertThat(result.shortageTicketNumber()).isEqualTo("TKT-000043");
        org.mockito.ArgumentCaptor<com.courier.modules.support.application.command.CreateTicketCommand> ticket =
                org.mockito.ArgumentCaptor.forClass(com.courier.modules.support.application.command.CreateTicketCommand.class);
        verify(ticketService).create(ticket.capture());
        assertThat(ticket.getValue().description())
                .contains(shipment.getShipmentNumber() + " (2 of 3 packages scanned)")
                .doesNotContain(awb);
    }

    @Test
    @DisplayName("a short shipment is reported as an event with its package counts and ticket")
    void packageInScanPublishesTheShortage() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        org.springframework.test.util.ReflectionTestUtils.setField(shipment, "numberOfPackages", 3);
        String awb = shipment.getTrackingNumber();
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, awb)).thenReturn(Optional.of(shipment));
        when(ticketCategoryService.listCategories()).thenReturn(List.of(
                com.courier.modules.support.domain.TicketCategory.builder().name("Shipment Issue").active(true).build()));
        when(ticketService.create(any())).thenReturn(
                com.courier.modules.support.domain.Ticket.builder().ticketNumber("TKT-000044").build());

        service.inScan(DELIVERY_BRANCH, List.of(awb), "MFT-000002", List.of("AWB-GONE"), null, null,
                List.of(awb + "-001", awb + "-002"));

        org.mockito.ArgumentCaptor<Object> events = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
        var reported = events.getAllValues().stream()
                .filter(e -> e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.ShortageReported)
                .map(e -> (com.courier.modules.shipment.application.event.ShipmentEvent.ShortageReported) e)
                .findFirst().orElseThrow();
        assertThat(reported.receivingBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(reported.manifestNumber()).isEqualTo("MFT-000002");
        assertThat(reported.ticketNumber()).isEqualTo("TKT-000044");
        assertThat(reported.entries()).containsExactly(
                new com.courier.modules.shipment.application.event.ShipmentEvent.ShortEntry("AWB-GONE", null, null),
                new com.courier.modules.shipment.application.event.ShipmentEvent.ShortEntry(awb, 2, 3));
    }

    @Test
    @DisplayName("a received shipment is announced as in-scanned at the receiving branch")
    void inScanPublishesInScanned() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        UUID manifestId = UUID.randomUUID();
        shipment.setManifestId(manifestId);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, List.of(), null, null);

        verify(eventPublisher).publishEvent(org.mockito.ArgumentMatchers.argThat((Object e) ->
                e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.InScanned i
                        && i.branchId().equals(DELIVERY_BRANCH) && i.shipmentId().equals(shipment.getId())
                        && manifestId.equals(i.manifestId())));
    }

    @Test
    @DisplayName("an in-scan at a crossing hub announces the manifest the shipment came off")
    void hubInScanPublishesTheManifestItLeft() {
        UUID hub = UUID.randomUUID();
        UUID manifestId = UUID.randomUUID();
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setNextLocationId(hub);
        shipment.setManifestId(manifestId);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        service.inScan(hub, List.of(shipment.getTrackingNumber()), null, List.of(), null, null);

        assertThat(shipment.getManifestId()).isNull();
        verify(eventPublisher).publishEvent(org.mockito.ArgumentMatchers.argThat((Object e) ->
                e instanceof com.courier.modules.shipment.application.event.ShipmentEvent.InScanned i
                        && manifestId.equals(i.manifestId())));
    }

    @Test
    @DisplayName("inScan never touches the ticket service when nothing is reported missing")
    void inScanWithoutShortageRaisesNoTicket() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));

        var result = service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, List.of(), null, null);

        assertThat(result.shortageTicketNumber()).isNull();
        verify(ticketService, never()).create(any());
        assertThat(shipment.getManifestId()).isNull();
    }

    @Test
    @DisplayName("inScan at the last crossing hub routes nextLocationId straight to the "
            + "delivery branch once CrossingService reports no further hop")
    void inScanAtLastCrossingHopRoutesToDeliveryBranch() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH)).thenReturn(Optional.empty());

        service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
        assertThat(shipment.getNextLocationId()).isEqualTo(DELIVERY_BRANCH);
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes a TO_PAY wallet-debit "
            + "event immediately, ahead of actual delivery")
    void inScanAtFinalDestinationPublishesToPayEvent() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("300.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().netAmount()).isEqualByComparingTo("300.0000");
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch never publishes the TO_PAY "
            + "event for COD — the consignee's amount, only real once actually collected at delivery")
    void inScanAtFinalDestinationSkipsToPayEventForCod() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
    }

    @Test
    @DisplayName("inScan at a crossing hub never publishes the TO_PAY event even for a TO_PAY "
            + "shipment — only its own final delivery branch's in-scan does")
    void inScanAtCrossingHubSkipsToPayEvent() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        shipment.setCurrentLocationId(BOOKING_BRANCH);
        shipment.setNextLocationId(CROSSING_BRANCH);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(crossingService.arriveAt(shipment.getId(), CROSSING_BRANCH))
                .thenReturn(Optional.of(SECOND_CROSSING_BRANCH));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));

        service.inScan(CROSSING_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.ToPayReceivedAtDeliveryBranch.class));
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch credits only the "
            + "booking branch's own commission (not the company's) for a PREPAID shipment "
            + "when its booking branch has instantCommission on")
    void inScanAtFinalDestinationPublishesCommissionWhenInstant() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.getById(shipment.getBookingBranchId())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(true).build());
        when(branchService.instantCommissionOf(shipment.getBookingBranchId())).thenReturn(true);

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.InScanCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        // commissionOnBasicFreight (10) + branchCommissionOnOtherAmount (5), never the
        // stored totalCommission, which also folds in the company's own cut.
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
        assertThat(captor.getValue().shipmentId()).isEqualTo(shipment.getId());
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(shipment.getBookingBranchId());
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes no commission "
            + "when the booking branch has instantCommission off")
    void inScanAtFinalDestinationSkipsCommissionWhenNotInstant() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.getById(shipment.getBookingBranchId())).thenReturn(
                Branch.builder().branchCode("PUNE").instantCommission(false).build());

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    @Test
    @DisplayName("inScan at the shipment's own final delivery branch publishes no booking-branch "
            + "commission for a TO_PAY/COD shipment — that credits later, on actual delivery")
    void inScanAtFinalDestinationSkipsCommissionWhenNotCollectAtBooking() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByCompanyIdAndTrackingNumber(COMPANY, shipment.getTrackingNumber()))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().netAmount(BigDecimal.ZERO).build()));

        service.inScan(DELIVERY_BRANCH, List.of(shipment.getTrackingNumber()), null, null, null, null);

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.InScanCommissionEarned.class));
    }

    // -------------------------------------------------------------------- setDrsHireCharge

    @Test
    @DisplayName("a DRS hire charge is stamped on every row but counted once per DRS in the detail")
    void hireChargeCountsOncePerDrs() {
        UUID user = UUID.randomUUID();
        UUID branch = UUID.randomUUID();
        java.util.function.Function<String, DeliveryAssignment> row = drs -> DeliveryAssignment.builder()
                .shipmentId(UUID.randomUUID()).deliveryUserId(user).deliveryBranchId(branch).drsNumber(drs).build();
        List<DeliveryAssignment> first = List.of(row.apply("DRS1"), row.apply("DRS1"));
        List<DeliveryAssignment> second = List.of(row.apply("DRS2"));
        when(deliveryAssignmentRepository.findByCompanyAndDrsNumber(COMPANY, "DRS1")).thenReturn(first);
        when(deliveryAssignmentRepository.findByCompanyAndDrsNumber(COMPANY, "DRS2")).thenReturn(second);

        service.setDrsHireCharge("DRS1", new BigDecimal("500"));
        service.setDrsHireCharge("DRS2", new BigDecimal("200"));

        assertThat(first).allSatisfy(r -> assertThat(r.getHireCharge()).isEqualByComparingTo("500"));
        when(deliveryAssignmentRepository.findByCompanyAndAssignedAtBetween(eq(COMPANY), any(), any()))
                .thenReturn(java.util.stream.Stream.concat(first.stream(), second.stream()).toList());
        assertThat(service.getDrsDetail(user, null, null, branch, java.time.LocalDate.now()).hireCharge())
                .isEqualByComparingTo("700");
    }

    // -------------------------------------------------------------------- requireVendor

    @Test
    @DisplayName("requireVendor refuses an ordinary branch and accepts a vendor")
    void requireVendorChecksBranchType() {
        UUID branch = UUID.randomUUID();
        UUID vendor = UUID.randomUUID();
        when(branchService.getById(branch)).thenReturn(Branch.builder().branchName("Pune Main")
                .branchType(com.courier.modules.company.domain.BranchType.BRANCH).build());
        when(branchService.getById(vendor)).thenReturn(Branch.builder().branchName("Speedy")
                .branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER).build());

        assertThatThrownBy(() -> service.requireVendor(branch)).hasMessageContaining("Pune Main is not a vendor");
        service.requireVendor(vendor);
    }

    // -------------------------------------------------------------------- assignOutForDelivery

    @Test
    @DisplayName("assignOutForDelivery refuses a shipment that is not IN_SCAN")
    void outForDeliveryRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.DISPATCHED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("assignOutForDelivery creates a DeliveryAssignment and moves the shipment to OUT_FOR_DELIVERY")
    void outForDeliveryHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        UUID deliveryUser = UUID.randomUUID();
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        var result = service.assignOutForDelivery(List.of(shipment.getId()), deliveryUser, null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    // ------------------------------------------------- assignOutForDelivery: hub manager scope

    private static final UUID HUB = UUID.randomUUID();

    /** Signs a HUB_MANAGER in, staffed at {@link #HUB}. */
    private void signedInAtHub() {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "hub@test.com", Set.of(Roles.HUB_MANAGER), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        com.courier.modules.company.domain.User me =
                org.mockito.Mockito.mock(com.courier.modules.company.domain.User.class);
        when(me.getBranchId()).thenReturn(HUB);
        when(userService.getCurrent()).thenReturn(me);
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(any(), any())).thenReturn(Optional.empty());
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private Shipment stored(Shipment shipment) {
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        return shipment;
    }

    @Test
    @DisplayName("a hub manager puts a shipment its hub delivers on a DRS")
    void hubManagerAssignsOwnHubShipment() {
        signedInAtHub();
        Shipment shipment = stored(shipment(ShipmentStatus.IN_SCAN));
        shipment.setDeliveryBranchId(HUB);

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("a hub manager delivers straight from the hub a shipment received there with no delivery branch")
    void hubManagerAssignsShipmentReceivedAtHub() {
        signedInAtHub();
        Shipment shipment = stored(shipment(ShipmentStatus.READY_FOR_MANIFEST));
        shipment.setDeliveryBranchId(null);
        shipment.setCurrentLocationId(HUB);

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.successCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("a hub manager cannot put another branch's shipment on its DRS")
    void hubManagerRefusedOtherBranchShipment() {
        signedInAtHub();
        Shipment shipment = stored(shipment(ShipmentStatus.IN_SCAN)); // delivery branch DELIVERY_BRANCH

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(result.results().get(0).message()).contains("not at your branch");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
    }

    @Test
    @DisplayName("a hub manager cannot deliver a shipment waiting at another hub")
    void hubManagerRefusedShipmentAtAnotherHub() {
        signedInAtHub();
        Shipment shipment = stored(shipment(ShipmentStatus.READY_FOR_MANIFEST));
        shipment.setDeliveryBranchId(null);
        shipment.setCurrentLocationId(CROSSING_BRANCH);

        var result = service.assignOutForDelivery(List.of(shipment.getId()), UUID.randomUUID(), null, null, null);

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    // -------------------------------------------------------------------- deliver

    @Test
    @DisplayName("deliver refuses a shipment that is not OUT_FOR_DELIVERY")
    void deliverRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("OUT_FOR_DELIVERY");
    }

    @Test
    @DisplayName("deliver requires a receiver name")
    void deliverRequiresReceiverName() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand(" ", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("receiver name");
    }

    @Test
    @DisplayName("deliver closes the assignment and moves the shipment to DELIVERED")
    void deliverHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(assignment.getStatus()).isEqualTo(DeliveryAssignmentStatus.DELIVERED);
        assertThat(assignment.getReceiverName()).isEqualTo("Rahul Verma");
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
    }

    // ------------------------------------------------------------ failed delivery (V135)

    private DeliveryAssignment assignedFor(Shipment shipment) {
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).deliveryUserId(UUID.randomUUID())
                .deliveryBranchId(shipment.getDeliveryBranchId()).drsNumber("DRS-1")
                .status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deliveryAttemptRepository.save(any(com.courier.modules.shipment.domain.DeliveryAttempt.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        return assignment;
    }

    @Test
    @DisplayName("failed attempt 1 of 3 sends the shipment back to IN_SCAN for the next DRS")
    void failedDeliveryFirstAttemptRetries() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        DeliveryAssignment assignment = assignedFor(shipment);
        when(deliveryAttemptRepository.countByCompanyIdAndShipmentId(COMPANY, shipment.getId())).thenReturn(0L);

        ShipmentService.DeliveryAttemptResult r = service.recordFailedDelivery(shipment.getId(),
                new ShipmentService.FailedDeliveryCommand(
                        com.courier.modules.shipment.domain.DeliveryFailureReason.CUSTOMER_UNAVAILABLE, " "));

        assertThat(r.shipment().getStatus()).isEqualTo(ShipmentStatus.IN_SCAN);
        assertThat(r.attempt().getAttemptNo()).isEqualTo(1);
        assertThat(r.attempt().getOutcome()).isEqualTo(com.courier.modules.shipment.domain.DeliveryAttemptOutcome.RETRY);
        assertThat(r.attempt().getRemarks()).isNull();
        assertThat(r.attempt().getDrsNumber()).isEqualTo("DRS-1");
        assertThat(assignment.getStatus()).isEqualTo(DeliveryAssignmentStatus.FAILED);
        verify(auditService).record(eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_DELIVERY_FAILED),
                any(), eq(shipment.getId()), any());
    }

    @Test
    @DisplayName("third failed attempt returns the shipment to origin (RETURNED)")
    void failedDeliveryThirdAttemptIsRto() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setCurrentLocationId(DELIVERY_BRANCH);
        assignedFor(shipment);
        when(deliveryAttemptRepository.countByCompanyIdAndShipmentId(COMPANY, shipment.getId())).thenReturn(2L);

        ShipmentService.DeliveryAttemptResult r = service.recordFailedDelivery(shipment.getId(),
                new ShipmentService.FailedDeliveryCommand(
                        com.courier.modules.shipment.domain.DeliveryFailureReason.CUSTOMER_REFUSED, "Did not order"));

        assertThat(r.shipment().getStatus()).isEqualTo(ShipmentStatus.RETURNED);
        assertThat(r.attempt().getAttemptNo()).isEqualTo(3);
        assertThat(r.attempt().getOutcome()).isEqualTo(com.courier.modules.shipment.domain.DeliveryAttemptOutcome.RTO);
        verify(auditService).record(eq(com.courier.shared.audit.domain.AuditAction.SHIPMENT_RETURNED_TO_ORIGIN),
                any(), eq(shipment.getId()), any());
    }

    @Test
    @DisplayName("hub-direct shipment goes back to READY_FOR_MANIFEST at the hub")
    void failedDeliveryHubDirectReturnsToReadyForManifest() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setDeliveryBranchId(null);
        shipment.setCurrentLocationId(UUID.randomUUID());
        assignedFor(shipment);
        when(deliveryAttemptRepository.countByCompanyIdAndShipmentId(COMPANY, shipment.getId())).thenReturn(0L);

        ShipmentService.DeliveryAttemptResult r = service.recordFailedDelivery(shipment.getId(),
                new ShipmentService.FailedDeliveryCommand(
                        com.courier.modules.shipment.domain.DeliveryFailureReason.ADDRESS_NOT_FOUND, null));

        assertThat(r.shipment().getStatus()).isEqualTo(ShipmentStatus.READY_FOR_MANIFEST);
    }

    @Test
    @DisplayName("failed delivery refuses a shipment that is not out for delivery")
    void failedDeliveryRefusesWrongStatus() {
        Shipment shipment = shipment(ShipmentStatus.IN_SCAN);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.recordFailedDelivery(shipment.getId(),
                new ShipmentService.FailedDeliveryCommand(
                        com.courier.modules.shipment.domain.DeliveryFailureReason.CUSTOMER_REFUSED, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("OUT_FOR_DELIVERY");
        verify(deliveryAttemptRepository, never()).save(any());
    }

    @Test
    @DisplayName("reason OTHER needs remarks")
    void failedDeliveryOtherNeedsRemarks() {
        assertThatThrownBy(() -> service.recordFailedDelivery(UUID.randomUUID(),
                new ShipmentService.FailedDeliveryCommand(
                        com.courier.modules.shipment.domain.DeliveryFailureReason.OTHER, "  ")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Other");
    }

    @Test
    @DisplayName("a new DRS after a failed attempt reopens the assignment")
    void reassignAfterFailureReopensAssignment() {
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .status(DeliveryAssignmentStatus.ASSIGNED).build();
        assignment.markFailed("Customer away");
        assignment.reassign(UUID.randomUUID(), DELIVERY_BRANCH);
        assertThat(assignment.getStatus()).isEqualTo(DeliveryAssignmentStatus.ASSIGNED);
    }

    private Shipment partnerDelivery(boolean podApproved) {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setPodApproved(podApproved);
        shipment.setDeliveryPincode("411001");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId())).thenReturn(Branch.builder()
                .branchCode("PDP-1").branchType(com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER)
                .drsChargePerQty(new BigDecimal("1.50")).deliveryCommissionRatePerKg(new BigDecimal("3.00"))
                .deliveryCommissionMinWeightKg(new BigDecimal("10")).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(2).build()));
        return shipment;
    }

    @Test
    @DisplayName("a Vendor cannot mark a shipment delivered without a POD photo")
    void partnerDeliveryRequiresPod() {
        Shipment shipment = partnerDelivery(false);

        assertThatThrownBy(() -> service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("POD photo is required");
        assertThat(shipment.getStatus()).isEqualTo(ShipmentStatus.OUT_FOR_DELIVERY);
    }

    @Test
    @DisplayName("a vendor delivery with a POD photo and an approved POD earns the branch DRS charge and "
            + "weight commission into its wallet, like any delivery branch, and no rate-card earning")
    void partnerDeliveryCreditsBranchCommissions() {
        Shipment shipment = partnerDelivery(true);

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/photo.jpg"));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PartnerDeliveryEarned.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        assertThat(delivered.isCommissionCredited()).isTrue();
    }

    @Test
    @DisplayName("a vendor delivery whose POD is not approved yet credits nothing until approval")
    void partnerDeliveryWaitsForPodApproval() {
        Shipment shipment = partnerDelivery(false);

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand("Rahul Verma", null, null, null, "https://pod/photo.jpg"));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.PartnerDeliveryEarned.class));
    }

    @Test
    @DisplayName("delivering a Direct Company Delivery shipment (no delivery branch) publishes none "
            + "of the delivery-branch-attributed money — no DRS charge, no weight commission, no COD debit")
    void deliverOnDirectDeliverySkipsAllDeliveryBranchMoney() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setDeliveryBranchId(null);
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build()));

        Shipment delivered = service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        assertThat(delivered.getStatus()).isEqualTo(ShipmentStatus.DELIVERED);
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(branchService, never()).getById(isNull());
    }

    @Test
    @DisplayName("delivering a Direct Company Delivery PAID shipment credits the booking branch's "
            + "own commission here, since it never got a real in-scan to credit it at")
    void deliverOnDirectDeliveryCreditsCollectAtBookingCommission() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        shipment.setDeliveryBranchId(null);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(ShipmentCharge.builder()
                        .commissionOnBasicFreight(new BigDecimal("10.0000"))
                        .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                        .build()));
        when(branchService.instantCommissionOf(shipment.getBookingBranchId())).thenReturn(true);

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.InScanCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(shipment.getBookingBranchId());
    }

    @Test
    @DisplayName("deliver publishes a DRS charge debit event for the delivery branch, "
            + "drsChargePerQty * total item quantity — once POD is already approved")
    void deliverPublishesDrsChargeEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering; see
        // deliverDoesNotPublishCommissionEventsWhenPodNotApproved for the gate itself.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00")).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        ShipmentItem.builder().quantity(2).build(),
                        ShipmentItem.builder().quantity(1).build()));

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DrsChargeApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().drsCharge()).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("deliver publishes a weight-based delivery commission event, rate * "
            + "max(chargeable weight, branch's minimum chargeable weight)")
    void deliverPublishesDeliveryWeightCommissionEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        // shipment's own chargeableWeight is 5.000 (see shipment()) — below the branch's
        // 10.00 kg floor, so the floor, not the actual weight, drives the amount.
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .deliveryCommissionRatePerKg(new BigDecimal("1.50"))
                        .deliveryCommissionMinWeightKg(new BigDecimal("10.00")).build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DeliveryWeightCommissionApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().amount()).isEqualByComparingTo("15.0000");
    }

    @Test
    @DisplayName("deliver publishes a wallet-debit event for the delivery branch for a real COD "
            + "(cash-on-delivery) payment mode")
    void deliverCollectAtDeliveryPublishesCodEvent() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(codPaymentMode());
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.CodCollectedAtDelivery.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().deliveryBranchId()).isEqualTo(DELIVERY_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        assertThat(captor.getValue().netAmount()).isEqualByComparingTo("450.0000");
    }

    @Test
    @DisplayName("deliver does NOT publish CodCollectedAtDelivery for TO_PAY — its freight was "
            + "already debited earlier, at in-scan")
    void deliverSkipsCodEventForToPay() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder().netAmount(new BigDecimal("450.0000")).build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.CodCollectedAtDelivery.class));
    }

    @Test
    @DisplayName("delivering a TO_PAY/COD shipment credits the booking branch's own commission "
            + "(not the company's) once payment is actually collected, when instantCommission is on")
    void deliverCollectAtDeliveryPublishesCommissionWhenInstant() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // Commission crediting is gated on podApproved (2026-09-08) — this test covers the
        // "POD already approved before delivery" ordering.
        shipment.setPodApproved(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(true).build());
        when(branchService.instantCommissionOf(BOOKING_BRANCH)).thenReturn(true);

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DeliveryCommissionEarned.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().bookingBranchId()).isEqualTo(BOOKING_BRANCH);
        assertThat(captor.getValue().shipmentNumber()).isEqualTo(shipment.getShipmentNumber());
        // commissionOnBasicFreight (10) + branchCommissionOnOtherAmount (5), never the
        // company's own cut.
        assertThat(captor.getValue().branchCommission()).isEqualByComparingTo("15.0000");
    }

    @Test
    @DisplayName("delivering a TO_PAY/COD shipment publishes no commission when the booking "
            + "branch has instantCommission off")
    void deliverCollectAtDeliverySkipsCommissionWhenNotInstant() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(false).build());

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
    }

    @Test
    @DisplayName("deliver publishes no delivery commission at all (DRS, weight, or booking-branch "
            + "commission) when POD hasn't been approved yet — commission crediting is gated on "
            + "podApproved (2026-09-08), not just DELIVERED")
    void deliverDoesNotPublishCommissionEventsWhenPodNotApproved() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        // podApproved defaults false — this shipment has never had a POD run against it.
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(false));
        ShipmentCharge charge = ShipmentCharge.builder()
                .netAmount(new BigDecimal("450.0000"))
                .commissionOnBasicFreight(new BigDecimal("10.0000"))
                .branchCommissionOnOtherAmount(new BigDecimal("5.0000"))
                .build();
        when(chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(charge));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00"))
                        .deliveryCommissionRatePerKg(new BigDecimal("1.50"))
                        .deliveryCommissionMinWeightKg(new BigDecimal("10.00")).build());
        when(branchService.getById(BOOKING_BRANCH))
                .thenReturn(Branch.builder().branchCode("MUMBAI").instantCommission(true).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(2).build()));

        service.deliver(shipment.getId(),
                new ShipmentService.DeliverCommand("Rahul Verma", "Left at gate", "1234", null, null));

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryCommissionEarned.class));
        assertThat(shipment.isCommissionCredited()).isFalse();
    }

    @Test
    @DisplayName("markPodApproved credits delivery commission for an already-DELIVERED shipment "
            + "that had no POD approved at delivery time")
    void markPodApprovedCreditsCommissionForAlreadyDeliveredShipment() {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE")
                        .drsChargePerQty(new BigDecimal("5.00"))
                        .deliveryCommissionRatePerKg(BigDecimal.ZERO)
                        .deliveryCommissionMinWeightKg(BigDecimal.ZERO).build());
        when(itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(ShipmentItem.builder().quantity(3).build()));

        service.markPodApproved(shipment.getId());

        assertThat(shipment.isPodApproved()).isTrue();
        assertThat(shipment.isCommissionCredited()).isTrue();
        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentEvent.DrsChargeApplicable.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().drsCharge()).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("markPodApproved is idempotent — a second call for an already-credited shipment "
            + "publishes nothing more")
    void markPodApprovedIsIdempotent() {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        shipment.setPodApproved(true);
        shipment.setCommissionCredited(true);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.markPodApproved(shipment.getId());

        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DeliveryWeightCommissionApplicable.class));
    }

    @Test
    @DisplayName("markPodApproved on a not-yet-delivered shipment only sets the flag — no commission "
            + "to credit until it's actually delivered")
    void markPodApprovedOnUndeliveredShipmentOnlySetsFlag() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        service.markPodApproved(shipment.getId());

        assertThat(shipment.isPodApproved()).isTrue();
        assertThat(shipment.isCommissionCredited()).isFalse();
        verify(eventPublisher, never()).publishEvent(any(ShipmentEvent.DrsChargeApplicable.class));
    }

    @Test
    @DisplayName("deliver records signature/photo urls as POD ShipmentAsset rows, not on the assignment")
    void deliverRecordsPodAssets() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        DeliveryAssignment assignment = DeliveryAssignment.builder()
                .shipmentId(shipment.getId()).status(DeliveryAssignmentStatus.ASSIGNED).build();
        when(deliveryAssignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(assignment));
        when(deliveryAssignmentRepository.save(any(DeliveryAssignment.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(paymentModeService.getById(shipment.getPaymentModeId())).thenReturn(paymentMode(true));
        when(branchService.getById(shipment.getDeliveryBranchId()))
                .thenReturn(Branch.builder().branchCode("PUNE").build());

        service.deliver(shipment.getId(), new ShipmentService.DeliverCommand(
                "Rahul Verma", "Left at gate", "1234", "https://x/sig.png", "https://x/photo.png"));

        var captor = org.mockito.ArgumentCaptor.forClass(ShipmentAsset.class);
        verify(shipmentAssetRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(ShipmentAsset::getKind)
                .containsExactlyInAnyOrder("SIGNATURE", "PHOTO");
        assertThat(captor.getAllValues()).allMatch(a -> a.getAssetType() == ShipmentAssetType.POD);
    }

    // -------------------------------------------------------------------- POD upload

    @Test
    @DisplayName("uploadPodFile refuses a kind other than PHOTO/SIGNATURE")
    void uploadPodFileRefusesUnknownKind() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "proof.jpg", "image/jpeg", "VIDEO")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("kind");
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadPodFile refuses a file extension outside the accepted set")
    void uploadPodFileRefusesUnacceptedExtension() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "proof.exe", "application/octet-stream", "PHOTO")))
                .isInstanceOf(BusinessRuleException.class);
        verify(fileStoragePort, never()).upload(any());
    }

    @Test
    @DisplayName("uploadPodFile stores the file and returns the URL the port hands back")
    void uploadPodFileHappyPath() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(fileStoragePort.upload(any())).thenReturn(
                new FileStoragePort.StoredFile("https://bucket.s3.amazonaws.com/pod/x.jpg", "pod/x.jpg"));

        String url = service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1, 2, 3}, "photo.JPG", "image/jpeg", "photo"));

        assertThat(url).isEqualTo("https://bucket.s3.amazonaws.com/pod/x.jpg");
        var captor = org.mockito.ArgumentCaptor.forClass(FileStoragePort.UploadRequest.class);
        verify(fileStoragePort).upload(captor.capture());
        assertThat(captor.getValue().keyPrefix()).isEqualTo("pod");
        assertThat(captor.getValue().filename()).contains(shipment.getId().toString()).endsWith(".jpg");
    }

    @Test
    @DisplayName("uploadPodFile surfaces the port's refusal when no storage backend is configured")
    void uploadPodFileBubblesUnconfiguredStorage() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(fileStoragePort.upload(any()))
                .thenThrow(new BusinessRuleException("File upload is not available: no storage backend is configured."));

        assertThatThrownBy(() -> service.uploadPodFile(shipment.getId(),
                new ShipmentService.UploadPodFileCommand(new byte[]{1}, "photo.jpg", "image/jpeg", "PHOTO")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no storage backend");
    }

    // -------------------------------------------------------------------- timeline

    @Test
    @DisplayName("timeline reports every named step, completed only for statuses actually reached")
    void timelineMarksCompletedSteps() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of());

        var steps = service.timeline(shipment.getId());

        assertThat(steps).hasSize(6);
        assertThat(steps).allMatch(s -> !s.completed());
    }

    private static com.courier.modules.shipment.domain.ShipmentStatusHistory step(
            ShipmentStatus previous, ShipmentStatus status, java.time.Instant at) {
        return com.courier.modules.shipment.domain.ShipmentStatusHistory.builder()
                .previousStatus(previous).status(status).changedAt(at).build();
    }

    @Test
    @DisplayName("timeline keeps both legs of a trip through a hub, in order")
    void timelineKeepsEveryLeg() {
        Shipment shipment = shipment(ShipmentStatus.DELIVERED);
        java.time.Instant t = java.time.Instant.parse("2026-12-20T14:00:00Z");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        step(null, ShipmentStatus.BOOKED, t),
                        step(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(10)),
                        step(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, t.plusSeconds(20)),
                        step(ShipmentStatus.DISPATCHED, ShipmentStatus.READY_FOR_MANIFEST, t.plusSeconds(30)),
                        step(ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(40)),
                        step(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, t.plusSeconds(50)),
                        step(ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, t.plusSeconds(60)),
                        step(ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, t.plusSeconds(70)),
                        step(ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED, t.plusSeconds(80))));

        var steps = service.timeline(shipment.getId());

        assertThat(steps).extracting(ShipmentService.TimelineStep::status).containsExactly(
                ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED,
                ShipmentStatus.IN_SCAN, ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED,
                ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED);
        assertThat(steps).allMatch(ShipmentService.TimelineStep::completed);
        assertThat(steps).extracting(ShipmentService.TimelineStep::changedAt).isSorted();
    }

    @Test
    @DisplayName("timeline drops a manifest step the shipment was later removed from")
    void timelineDropsUndoneManifest() {
        Shipment shipment = shipment(ShipmentStatus.MANIFEST_CREATED);
        java.time.Instant t = java.time.Instant.parse("2026-12-20T14:00:00Z");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        step(null, ShipmentStatus.BOOKED, t),
                        step(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(10)),
                        step(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.BOOKED, t.plusSeconds(20)),
                        step(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(30))));

        var steps = service.timeline(shipment.getId());

        assertThat(steps).extracting(ShipmentService.TimelineStep::status).containsExactly(
                ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED,
                ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED);
        assertThat(steps.get(1).changedAt()).isEqualTo(t.plusSeconds(30));
        assertThat(steps.subList(2, 6)).noneMatch(ShipmentService.TimelineStep::completed);
    }

    @Test
    @DisplayName("timeline drops the manifest and dispatch of a cancelled dispatched manifest")
    void timelineDropsCancelledDispatch() {
        Shipment shipment = shipment(ShipmentStatus.READY_FOR_MANIFEST);
        java.time.Instant t = java.time.Instant.parse("2027-01-02T10:00:00Z");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY)).thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        step(null, ShipmentStatus.BOOKED, t),
                        step(ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(10)),
                        step(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.DISPATCHED, t.plusSeconds(20)),
                        step(ShipmentStatus.DISPATCHED, ShipmentStatus.MANIFEST_CREATED, t.plusSeconds(30)),
                        step(ShipmentStatus.MANIFEST_CREATED, ShipmentStatus.BOOKED, t.plusSeconds(31))));

        var steps = service.timeline(shipment.getId());

        assertThat(steps).hasSize(6);
        assertThat(steps).filteredOn(ShipmentService.TimelineStep::completed)
                .extracting(ShipmentService.TimelineStep::status).containsExactly(ShipmentStatus.BOOKED);
    }

    @Test
    @DisplayName("timeline counts a hub receive (DISPATCHED -> READY_FOR_MANIFEST) as the Received step")
    void timelineShowsHubReceiveAsReceived() {
        Shipment shipment = shipment(ShipmentStatus.OUT_FOR_DELIVERY);
        java.time.Instant hubAt = java.time.Instant.parse("2026-10-03T09:51:40Z");
        when(shipmentRepository.findByIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(Optional.of(shipment));
        when(historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), COMPANY))
                .thenReturn(List.of(
                        com.courier.modules.shipment.domain.ShipmentStatusHistory.builder()
                                .status(ShipmentStatus.DISPATCHED).previousStatus(ShipmentStatus.MANIFEST_CREATED)
                                .changedAt(hubAt.minusSeconds(3600)).build(),
                        com.courier.modules.shipment.domain.ShipmentStatusHistory.builder()
                                .status(ShipmentStatus.READY_FOR_MANIFEST).previousStatus(ShipmentStatus.DISPATCHED)
                                .changedAt(hubAt).build()));

        var received = service.timeline(shipment.getId()).stream()
                .filter(st -> st.status() == ShipmentStatus.IN_SCAN).findFirst().orElseThrow();

        assertThat(received.completed()).isTrue();
        assertThat(received.changedAt()).isEqualTo(hubAt);
    }

    // ---------------------------------------------------------------------- helpers

    private static Shipment shipment(ShipmentStatus status) {
        Shipment shipment = Shipment.builder()
                .shipmentNumber("SHP2607300000001")
                .trackingNumber("AWB" + UUID.randomUUID().toString().substring(0, 12))
                .bookingDate(LocalDate.of(2026, 7, 30))
                .bookingBranchId(BOOKING_BRANCH)
                .deliveryBranchId(DELIVERY_BRANCH)
                .pickupPincode("411001")
                .deliveryPincode("400008")
                .senderName("Asha Shah")
                .senderAddress("221B Baker Street, Pune")
                .senderContact("9876543210")
                .receiverName("Rahul Verma")
                .receiverAddress("12 MG Road, Mumbai")
                .receiverContact("9876500000")
                .serviceTypeId(UUID.randomUUID())
                .packageTypeId(UUID.randomUUID())
                .paymentModeId(UUID.randomUUID())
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

    /** {@code collectAtBooking=false} here means collect-at-delivery generically — in
     *  practice this is a TO_PAY-shaped mode ({@code cashOnDelivery} left false). Use
     *  {@link #codPaymentMode()} for a real cash-on-delivery mode. */
    private static PaymentMode paymentMode(boolean collectAtBooking) {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode(collectAtBooking ? "PAID" : "TO_PAY");
        paymentMode.setCollectAtBooking(collectAtBooking);
        paymentMode.setCollectAtDelivery(!collectAtBooking);
        return paymentMode;
    }

    /** A real cash-on-delivery mode — collects at delivery, and {@code cashOnDelivery} is
     *  the consignee's amount, not the freight. */
    private static PaymentMode codPaymentMode() {
        PaymentMode paymentMode = new PaymentMode();
        paymentMode.setCode("COD");
        paymentMode.setCollectAtDelivery(true);
        paymentMode.setCashOnDelivery(true);
        return paymentMode;
    }
}
