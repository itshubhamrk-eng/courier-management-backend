package com.courier.modules.shipment.application;

import com.courier.modules.communication.application.CommunicationConfigJson;
import com.courier.modules.communication.application.CommunicationSettingService;
import com.courier.modules.communication.application.provider.ProviderSendException;
import com.courier.modules.communication.application.provider.SmsProvider;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.CommunicationSetting;
import com.courier.modules.crossing.application.CrossingService;
import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.application.ServiceTypeService;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.application.RouteService;
import com.courier.modules.master.domain.Route;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.PricingProperties;
import com.courier.modules.pricing.application.PricingResult;
import com.courier.modules.pricing.application.command.PricingCommand;
import com.courier.modules.pricing.domain.ChargeableWeightCalculator;
import com.courier.modules.pricing.domain.RoundingRule;
import com.courier.modules.pricing.domain.VolumetricCalculator;
import com.courier.modules.pricing.domain.WeightCalculator;
import com.courier.modules.rate.application.RateService;
import com.courier.modules.rate.domain.Rate;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.shipment.application.command.ShipmentGstCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.modules.shipment.domain.PackageScanTally;
import com.courier.modules.shipment.domain.BranchShipmentSequenceRepository;
import com.courier.modules.shipment.domain.ReleasedShipmentNumberRepository;
import com.courier.modules.shipment.domain.CompanyDrsSequenceRepository;
import com.courier.modules.shipment.domain.CompanyShipmentSequenceRepository;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.FlowType;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryAssignmentStatus;
import com.courier.modules.shipment.domain.DeliveryDispatchOtp;
import com.courier.modules.shipment.domain.DeliveryDispatchOtpRepository;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.BranchCommissionSummary;
import com.courier.modules.shipment.domain.BranchPerformanceSummary;
import com.courier.modules.shipment.domain.PackageId;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentType;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentInvoice;
import com.courier.modules.shipment.domain.ShipmentItemRepository;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetRepository;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentSpecifications;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentSummaryStats;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.modules.shipment.domain.VendorAuditRow;
import com.courier.modules.support.application.TicketCategoryService;
import com.courier.modules.support.application.TicketService;
import com.courier.modules.support.application.command.CreateTicketCommand;
import com.courier.modules.support.domain.Ticket;
import com.courier.modules.support.domain.TicketCategory;
import com.courier.modules.support.domain.TicketPriority;
import com.courier.shared.activity.application.ActivityContext;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.activity.application.EntityActivityRecorder;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.PublicEndpoint;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.Comparator;
import com.courier.modules.finance.application.command.BookingDebitCommand;
import com.courier.modules.finance.application.command.ShipmentReversalCommand;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Shipment Booking use cases. Per-method {@code @PreAuthorize} gates by JWT role tier —
 * see {@link ShipmentService} for the audiences. Company isolation is the project's usual
 * two layers: the Hibernate filter, plus {@code findByIdWithinCompany} on every single-row
 * load, so a foreign shipment id 404s.
 *
 * <p>This class orchestrates; it does not re-decide. Sender/receiver are plain text typed
 * at booking time, stored on the shipment row exactly as typed — {@link Shipment} itself
 * still carries no {@code customerId} FK. On {@link #create}, both are separately
 * find-or-created as {@code Customer} master data by exact mobile match
 * ({@link CustomerService#findOrCreateForBooking}), purely so the next booking's
 * name/mobile search surfaces them — that write never affects the shipment's own fields
 * and its failure is not expected (see the method for why it isn't wrapped defensively).
 * Every cross-module id it does still carry
 * (branch, service/package/payment type, route, rate) is validated by the module that owns
 * it — most of that validation happens inside one call to
 * {@link PricingEngine#calculate}, which already runs route, serviceability, rate and
 * weight-slab validation. See the class-level notes on each private helper for exactly
 * which module answers which question.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentServiceImpl implements ShipmentService {

    private static final String ENTITY = "Shipment";

    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String READERS = "isAuthenticated()";

    // Decided by permission ticks (see docs/superpowers/plans/shipment-tick-map.md):
    /** Book a shipment: Create on any of the four booking menus. */
    private static final String CAN_BOOK = "@ticks.canAnyOrInApp('booking:CREATE', 'quick-booking:CREATE', "
            + "'business-booking:CREATE', 'consignment-booking:CREATE')";
    /** Edit a shipment: Update on Shipment Search, or any Hub Manager (owner, 2027-01-02); BOOKED-only still applies. */
    private static final String CAN_EDIT = "@ticks.canOrRole('shipment-search', 'UPDATE', 'HUB_MANAGER')";
    /** Cancel a shipment: Delete on Shipment Search. */
    private static final String CAN_CANCEL = "@ticks.can('shipment-search', 'DELETE')";

    /** Narrower than {@link #WRITERS} on purpose — {@link #overrideStatus} bypasses the
     *  normal per-screen flow entirely, so it stays out of an {@code OPERATOR}'s reach. */
    private static final String OVERRIDE_WRITERS =
            "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.BRANCH_MANAGER + "')";

    private static final int DEFAULT_OTP_EXPIRY_MINUTES = 5;
    private static final SecureRandom OTP_RANDOM = new SecureRandom();

    /** The YYMM prefix of a tracking number — UTC, so the month never depends on the
     *  server's local timezone. */
    private static final DateTimeFormatter YEAR_MONTH =
            DateTimeFormatter.ofPattern("yyMM").withZone(ZoneOffset.UTC);

    private final ShipmentRepository shipmentRepository;
    private final ShipmentItemRepository itemRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final ShipmentStatusHistoryRepository historyRepository;
    private final ShipmentDocumentRepository documentRepository;
    private final DeliveryAssignmentRepository deliveryAssignmentRepository;
    private final com.courier.modules.shipment.domain.DeliveryAttemptRepository deliveryAttemptRepository;
    private final BranchShipmentSequenceRepository branchShipmentSequenceRepository;
    private final ReleasedShipmentNumberRepository releasedShipmentNumberRepository;
    private final CompanyShipmentSequenceRepository companyShipmentSequenceRepository;
    private final CompanyDrsSequenceRepository companyDrsSequenceRepository;

    private final ServiceTypeService serviceTypeService;
    private final PackageTypeService packageTypeService;
    private final PaymentModeService paymentModeService;
    private final RateService rateService;
    private final RouteService routeService;
    private final PricingEngine pricingEngine;
    private final PricingProperties pricingProperties;
    private final WalletService walletService;
    private final com.courier.modules.company.application.UserService userService;
    private final com.courier.modules.company.application.BranchService branchService;
    private final com.courier.modules.shipment.domain.BranchLookupPort branchLookup;
    private final CustomerService customerService;
    private final CrossingService crossingService;
    private final TicketService ticketService;
    private final TicketCategoryService ticketCategoryService;
    private final EwayBillService ewayBillService;
    private final FreightCalculationService freightCalculationService;
    private final com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator applicableChargesCalculator;

    private final AuditService auditService;

    /** Per-record activity trail (who/when/where + old/new). Optional so unit tests that build
     *  this service by hand keep working; null simply means "do not record". */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EntityActivityRecorder activity;

    /** Permission ticks for checks made inside a method (Booked at change). Optional for
     *  hand-built unit tests: null means "no tick". */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.shared.security.Ticks ticks;

    /** Owner's rule 2026-12-31: TBB money is for Company Admin only. Report totals leave TBB
     *  amounts out for everyone else. Optional for hand-built unit tests: null hides nothing. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;

    /**
     * Other Charges for a new booking. A TBB customer's zone extras (docket, mathadi, pack,
     * fuel, FOV) are normally filled in by the booking screen from the freight preview and sent
     * inside Other Charges. A caller who may not see TBB money gets that preview without them;
     * its screen then sends only the desk's own additions with {@code addCustomerExtras}, and the
     * customer's extras are added on top here — the stored price is the same whoever books it.
     * Only for a caller who really is hidden from them; anyone else's otherCharges stand as sent.
     */
    private BigDecimal otherChargesFor(CreateShipmentCommand command, FreightCalculationResult freightCalc) {
        BigDecimal own = command.otherCharges() == null ? BigDecimal.ZERO : command.otherCharges();
        if (Boolean.TRUE.equals(command.addCustomerExtras())
                && freightCalc != null && freightCalc.customerExtraCharges() != null
                && freightCalc.customerExtraCharges().signum() > 0
                && tbbVisibility != null && tbbVisibility.hides(command.paymentModeId())) {
            return own.add(freightCalc.customerExtraCharges());
        }
        return own;
    }

    /** Payment modes whose money the caller must not see summed into a total. */
    private java.util.function.Predicate<UUID> tbbHidden() {
        return tbbVisibility == null ? id -> false : tbbVisibility.hiddenModes();
    }

    private void trail(String entityType, UUID entityId, String action, String description,
                       Map<String, Object> oldValue, Map<String, Object> newValue) {
        if (activity != null && entityId != null) {
            activity.record(entityType, entityId, action, description, oldValue, newValue);
        }
    }

    private void trailDrs(String drsNumber, String action, String description,
                          Map<String, Object> oldValue, Map<String, Object> newValue) {
        if (activity != null && drsNumber != null) {
            activity.recordDrs(drsNumber, action, description, oldValue, newValue);
        }
    }

    /** The shipment fields (and money columns) an edit can change, for before/after comparison. */
    private Map<String, Object> snapshot(Shipment s, ShipmentCharge c) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("senderName", s.getSenderName());
        m.put("senderAddress", s.getSenderAddress());
        m.put("senderContact", s.getSenderContact());
        m.put("receiverName", s.getReceiverName());
        m.put("receiverAddress", s.getReceiverAddress());
        m.put("receiverContact", s.getReceiverContact());
        m.put("pickupPincode", s.getPickupPincode());
        m.put("deliveryPincode", s.getDeliveryPincode());
        m.put("serviceTypeId", s.getServiceTypeId());
        m.put("packageTypeId", s.getPackageTypeId());
        m.put("paymentModeId", s.getPaymentModeId());
        m.put("shipmentType", s.getShipmentType());
        m.put("bookingDate", s.getBookingDate());
        m.put("actualWeight", s.getActualWeight());
        m.put("chargeableWeight", s.getChargeableWeight());
        m.put("declaredValue", s.getDeclaredValue());
        m.put("numberOfPackages", s.getNumberOfPackages());
        m.put("invoiceValue", s.getInvoiceValue());
        m.put("deliveryType", s.getDeliveryType());
        m.put("remarks", s.getRemarks());
        m.put("bookedAt", s.getBookedAt());
        if (c != null) {
            m.put("freight", c.getFreight());
            m.put("ratePerKg", c.getRatePerKgOverride());
            m.put("otherCharges", c.getOtherCharges());
            m.put("odaCharge", c.getOdaCharge());
            m.put("gstAmount", c.getGstAmount());
            m.put("netAmount", c.getNetAmount());
        }
        return m;
    }

    private Map<String, Object> snapshot(Shipment s, UUID companyId) {
        return snapshot(s, chargeRepository.findByShipmentIdWithinCompany(s.getId(), companyId).orElse(null));
    }

    /** Records one "what changed" event if anything did — field by field, old and new. */
    private void trailChange(Shipment s, String action, String description,
                             Map<String, Object> before, Map<String, Object> after) {
        Map<String, Map<String, Object>> d = EntityActivityRecorder.diff(before, after);
        if (!d.get("new").isEmpty()) {
            trail(EntityActivityRecorder.SHIPMENT, s.getId(), action,
                    description + " " + s.getShipmentNumber(), d.get("old"), d.get("new"));
        }
    }
    private final ApplicationEventPublisher eventPublisher;
    private final FileStoragePort fileStoragePort;
    private final ShipmentAssetRepository shipmentAssetRepository;

    private final DeliveryDispatchOtpRepository deliveryDispatchOtpRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.courier.modules.company.application.CompanySettingsService companySettingsService;
    private final CommunicationSettingService communicationSettingService;
    private final SmsProvider smsProvider;
    private final ObjectMapper objectMapper;
    private final com.courier.modules.shipment.domain.ShipmentInvoiceRepository invoiceRepository;
    private final com.courier.modules.shipment.domain.GstStateLookupPort gstStateLookup;
    private final com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort boxRates;

    // ------------------------------------------------------------------- create

    @Override
    @Transactional
    // Narrower than WRITERS: booking is the one method named in the Menu + Permission
    // Management example (Shipment Booking -> SHIPMENT_CREATE), retrofit onto the
    // permission catalogue rather than the coarser role-tier check every other WRITERS
    // method here still uses.
    @PreAuthorize(CAN_BOOK)
    public Shipment create(CreateShipmentCommand requested) {
        UUID companyId = requireCompany();
        // "Book on behalf of": from here on the command is the chosen branch's own booking.
        OnBehalf onBehalf = onBehalf(requested);
        CreateShipmentCommand command = onBehalf == null ? requested
                : requested.forBookingBranch(onBehalf.branch().getId());

        BookingQuote q = quote(command, companyId, false, onBehalf);
        List<ShipmentItem> items = q.items();
        LocalDate bookingDate = q.bookingDate();
        boolean crossing = q.crossing();
        UUID firstCrossingBranch = q.firstCrossingBranch();
        com.courier.modules.company.domain.Branch bookingBranch = q.bookingBranch();
        FlowType flowType = q.flowType();
        UUID msrtcDeliveryBranchId = q.msrtcDeliveryBranchId();
        String manualShipmentNumber = q.manualShipmentNumber();
        boolean ewayBillRequired = q.ewayBillRequired();
        WeightSummary weight = q.weight();
        FreightCalculationResult freightCalc = q.freightCalc();
        PricingResult priced = q.priced();
        PaymentMode paymentMode = q.paymentMode();
        ServiceType serviceType = q.serviceType();
        BigDecimal otherCharges = q.otherCharges();
        BigDecimal appointmentDeliveryCharge = q.appointmentDeliveryCharge();
        boolean insuranceApplicable = q.insuranceApplicable();
        DeliveryType deliveryType = q.deliveryType();
        BigDecimal doorDeliveryCharge = q.doorDeliveryCharge();
        BigDecimal toPayCharge = q.toPayCharge();
        BigDecimal netAmount = q.netAmount();

        // Checked in quote(): CUSTOMER only for a hub booking branch.
        BookedAt bookedAt = command.bookedAt() == null ? BookedAt.HUB : command.bookedAt();

        if (paymentMode.isCollectAtBooking()) {
            requireSufficientBalance(command.bookingBranchId(), netAmount, onBehalf != null);
        }
        // The parcel is where it was booked: the hub, for an on-behalf booking.
        UUID heldAt = onBehalf == null ? command.bookingBranchId() : onBehalf.hub().getId();

        Shipment shipment = Shipment.builder()
                .shipmentNumber(manualShipmentNumber != null && !manualShipmentNumber.isEmpty()
                        ? manualShipmentNumber
                        : nextShipmentNumber(companyId, command.bookingBranchId(), bookingBranch.getBranchCode()))
                .trackingNumber(nextTrackingNumber(companyId))
                .bookingDate(bookingDate)
                .bookingBranchId(command.bookingBranchId())
                .flowType(flowType)
                .deliveryBranchId(msrtcDeliveryBranchId)
                .fromCity(bookingBranch.getCity())
                .toCity(freightCalc.destinationCityName())
                .currentLocationId(heldAt)
                .bookedByBranchId(onBehalf == null ? null : onBehalf.hub().getId())
                .nextLocationId(flowType == FlowType.MSRTC ? msrtcDeliveryBranchId
                        : (crossing ? firstCrossingBranch : null))
                .pickupPincode(command.pickupPincode())
                .deliveryPincode(command.deliveryPincode())
                .destinationAreaId(command.destinationAreaId())
                .businessCustomerId(command.businessCustomerId())
                .senderName(command.senderName())
                .senderAddress(command.senderAddress())
                .senderContact(command.senderContact())
                .receiverName(command.receiverName())
                .receiverAddress(command.receiverAddress())
                .receiverContact(command.receiverContact())
                .serviceTypeId(command.serviceTypeId())
                .packageTypeId(command.packageTypeId())
                .paymentModeId(command.paymentModeId())
                .shipmentType(command.shipmentType() == null ? ShipmentType.NON_DOCUMENT : command.shipmentType())
                .expectedDeliveryDate(expectedDeliveryDate(bookingDate, serviceType))
                .actualWeight(weight.actualWeight())
                .volumetricWeight(weight.volumetricWeight())
                .chargeableWeight(weight.chargeableWeight())
                .declaredValue(command.declaredValue())
                .numberOfPackages(command.numberOfPackages() == null ? 1 : command.numberOfPackages())
                .status(ShipmentStatus.BOOKED)
                .remarks(command.remarks())
                .invoiceNumber(blankToNull(command.invoiceNumber()))
                .dodText(blankToNull(command.dodText()))
                .codText(blankToNull(command.codText()))
                .invoiceValue(command.invoiceValue())
                .ewayBillRequired(ewayBillRequired)
                .appointmentDelivery(Boolean.TRUE.equals(command.appointmentDelivery()))
                .appointmentDate(command.appointmentDate())
                .appointmentTimeSlot(command.appointmentTimeSlot())
                .insuranceApplicable(insuranceApplicable)
                .deliveryType(deliveryType)
                .rateNotSet(q.rateNotSet())
                .rateNotSetSince(q.rateNotSet() ? Instant.now() : null)
                .bookedAt(bookedAt)
                .build();
        boolean gstRelevant = ewayBillRequired || command.gst() != null || command.ewayBill() != null;
        if (gstRelevant) {
            applyPartyGst(shipment, command.gst(), command.ewayBill(), false);
        }
        List<ShipmentInvoice> invoices = desiredInvoices(command.gst(), command.ewayBill(), command.invoiceValue(),
                shipment.getInvoiceNumber());
        if (shipment.getInvoiceNumber() == null && !invoices.isEmpty()) {
            shipment.setInvoiceNumber(invoiceDisplayText(invoices));
        }
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        saveNewInvoices(saved, companyId, invoices);
        linkItemsToInvoices(items, command.items(), invoices);

        if (ewayBillRequired) {
            ewayBillService.generatePartAForShipment(saved.getId(), command.ewayBill(),
                    ewayBillContext(saved, items, invoices, command.ewayBill()));
        } else if (command.ewayBill() != null) {
            ewayBillService.upsertForShipment(saved.getId(), command.ewayBill());
        }

        // Reuse-or-create master data for next time's search suggestion; not a shipment
        // field, so a bad name/mobile here fails the whole booking same as any other
        // write in this transaction — no separate try/catch carve-out for it.
        customerService.findOrCreateForBooking(command.senderName(), command.senderContact());
        customerService.findOrCreateForBooking(command.receiverName(), command.receiverContact());

        persistItems(saved, companyId, items);
        // A manual-rate booking keeps its typed Rate/KG as the charge's override, so a later
        // edit or recalculation prices it at that rate again (see freightForBooked).
        BigDecimal storedRateOverride = command.businessCustomerId() == null && command.manualRatePerKg() != null
                ? command.manualRatePerKg().setScale(4, java.math.RoundingMode.HALF_UP) : q.ratePerKgOverride();
        ShipmentCharge savedCharge = persistCharges(saved, companyId, priced, otherCharges, q.odaCharge(), bookingBranch, freightCalc,
                storedRateOverride, appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge,
                command.invoiceValue(), command.dodCodCharge(), q.insuranceChargeOverride());
        String bookedRemark = q.rateNotSet()
                ? "Shipment booked — Rate Not Setup (customer has no rate for this lane yet)" : "Shipment booked";
        if (onBehalf == null) {
            appendHistory(saved, companyId, null, ShipmentStatus.BOOKED, bookedRemark);
        } else {
            appendHistory(saved, companyId, null, ShipmentStatus.BOOKED,
                    onBehalfRemark(onBehalf) + (q.rateNotSet() ? " — Rate Not Setup" : ""), heldAt, null, null);
        }

        if (crossing) {
            crossingService.createLegs(saved.getId(), command.crossingBranchIds(), command.crossingCharge());
        }

        log.info("Shipment {} ({}) booked in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        Map<String, Object> auditDetails = new java.util.LinkedHashMap<>(Map.of(
                "shipmentNumber", saved.getShipmentNumber(),
                "trackingNumber", saved.getTrackingNumber(),
                "netAmount", netAmount.toPlainString()));
        if (onBehalf != null) {
            auditDetails.put("bookedByBranchId", onBehalf.hub().getId().toString());
        }
        auditService.record(AuditAction.SHIPMENT_BOOKED, ENTITY, saved.getId(), auditDetails);

        if (paymentMode.isCollectAtBooking()) {
            // Commission itself is credited later, when the shipment is in-scanned at its
            // own final delivery branch — see ShipmentEvent.InScanCommissionEarned,
            // published from scanOneIn.
            eventPublisher.publishEvent(new ShipmentEvent.PrepaidBookingConfirmed(
                    saved.getId(), companyId, saved.getBookingBranchId(), saved.getShipmentNumber(),
                    netAmount, Instant.now(), onBehalf != null));
        }
        // On behalf of a branch, the parcel is already at the hub: under "first in-scan at a hub" the
        // branch's commission is earned now, as when the hub in-scans a parcel the branch sent it.
        // A Booked-at-Customer one earns it when the hub receives it from pickup.
        if (onBehalf != null && bookedAt != BookedAt.CUSTOMER && savedCharge != null) {
            creditHubArrivalCommission(saved, companyId, savedCharge);
        }
        eventPublisher.publishEvent(new ShipmentEvent.Booked(saved.getId(), companyId, Instant.now()));

        return saved;
    }

    /** Everything {@link #create} prices and validates before it writes anything. */
    private record BookingQuote(List<ShipmentItem> items, WeightSummary weight, LocalDate bookingDate, boolean crossing,
                                UUID firstCrossingBranch, com.courier.modules.company.domain.Branch bookingBranch,
                                FlowType flowType, UUID msrtcDeliveryBranchId, String manualShipmentNumber,
                                boolean ewayBillRequired, FreightCalculationResult freightCalc, PricingResult priced,
                                PaymentMode paymentMode, ServiceType serviceType, BigDecimal otherCharges,
                                BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                DeliveryType deliveryType, BigDecimal doorDeliveryCharge, BigDecimal toPayCharge,
                                BigDecimal netAmount, boolean rateNotSet, BigDecimal odaCharge,
                                BigDecimal ratePerKgOverride, BigDecimal insuranceChargeOverride) {
    }

    /**
     * The pricing and validation half of {@link #create}, shared with {@link #preview} so a
     * preview can never drift from what booking charges. {@code preview} only relaxes the
     * E-Way Bill data requirement (the operator may not have typed it yet); every other rule,
     * including freight configuration and rate/charge guards, applies the same.
     */
    private BookingQuote quote(CreateShipmentCommand command, UUID companyId, boolean preview, OnBehalf onBehalf) {
        List<ShipmentItem> items = buildItems(command.items(), command.actualWeight(),
                command.length(), command.width(), command.height());
        WeightSummary weight = summariseWeight(items, command.businessCustomerId());
        requireWithinPackageTypeCeiling(command.packageTypeId(), weight.actualWeight());

        LocalDate bookingDate = command.bookingDate() == null ? LocalDate.now() : command.bookingDate();

        boolean crossing = Boolean.TRUE.equals(command.crossing());
        if (crossing && (command.crossingBranchIds() == null || command.crossingBranchIds().isEmpty())) {
            throw new BusinessRuleException(
                    "Pick at least one branch this shipment is crossing through, or turn Crossing off.");
        }
        UUID firstCrossingBranch = crossing ? command.crossingBranchIds().get(0) : null;

        // On behalf: the branch was checked in onBehalf(), and a hub login may not "see" it directly.
        com.courier.modules.company.domain.Branch bookingBranch = onBehalf != null ? onBehalf.branch()
                : branchService.getById(command.bookingBranchId());

        // MSRTC books straight to a delivery branch picked (or resolved from the pincode) at
        // the counter, so it is the one flow that writes deliveryBranchId at booking. STANDARD
        // is untouched: its delivery branch is still assigned later, by Manifest Creation.
        FlowType flowType = command.flowType() == null ? FlowType.STANDARD : command.flowType();
        if (flowType == FlowType.MSRTC && command.bookedAt() == BookedAt.CUSTOMER) {
            throw new BusinessRuleException("Booked at Customer is only for hub bookings.");
        }
        if (flowType == FlowType.MSRTC && onBehalf != null) {
            throw new BusinessRuleException("Book on behalf of is for standard bookings, not MSRTC.");
        }
        // In the quote, so preview (Bulk Booking's row check) refuses it as create does. On behalf of a
        // branch, the hub is the one at the customer.
        if (command.bookedAt() == BookedAt.CUSTOMER) {
            requireHubBooking(onBehalf != null ? onBehalf.hub() : bookingBranch);
        }
        UUID msrtcDeliveryBranchId = null;
        if (flowType == FlowType.MSRTC) {
            msrtcDeliveryBranchId = requireMsrtcDeliveryBranch(companyId, command.bookingBranchId(),
                    command.deliveryBranchId(), crossing);
        }

        String manualShipmentNumber = command.manualShipmentNumber() == null
                ? null : command.manualShipmentNumber().trim();
        if (manualShipmentNumber != null && !manualShipmentNumber.isEmpty()
                && shipmentRepository.existsByCompanyIdAndShipmentNumber(companyId, manualShipmentNumber)) {
            throw new BusinessRuleException(
                    "Shipment number '%s' is already in use.".formatted(manualShipmentNumber));
        }

        // E-Way Bill gate, ahead of pricing and AWB generation, exactly where the brief's
        // own booking flow places it: no-op when invoiceValue does not exceed the
        // company's threshold, otherwise requires command.ewayBill() to carry at least an
        // invoice number/date — the minimum a Part-A request needs. Only missing *data*
        // blocks the booking; the actual provider call (below, after the shipment has an
        // id) never does — its failure is caught and persisted as FAILED, retryable later.
        boolean ewayBillRequired = ewayBillService.isRequired(command.invoiceValue());
        // Every invoice over the limit needs its own E-Way Bill No. Preview too, so Bulk Booking's
        // row check shows it before anything is booked.
        requireInvoiceEwayNumbers(desiredInvoices(command.gst(), command.ewayBill(), command.invoiceValue(),
                blankToNull(command.invoiceNumber())));
        if (!preview) {
            ewayBillService.requireBookingData(command.invoiceValue(), command.ewayBill());
            requireHsnForEwayBill(ewayBillRequired, command.ewayBill(), items);
        }

        // Freight is District Level Freight's own job now, not the Pricing Engine's —
        // authoritative, mandatory, never trusted from the frontend. Computed ahead of
        // `priceIt` (which still supplies fuel/handling/insurance/discount/round-off/GST%,
        // untouched) so a missing configuration blocks the booking before anything else
        // is validated. See `FreightCalculationServiceImpl` for the full sequence.
        // Consignment Booking with no TBB customer prices at the Rate/KG the desk typed.
        boolean manualRate = command.businessCustomerId() == null && command.manualRatePerKg() != null;
        PaymentMode paymentMode = paymentModeService.getById(command.paymentModeId());
        boolean rateNotSet = false;
        FreightCalculationResult freightCalc;
        if (manualRate) {
            freightCalc = freightCalculationService.calculateManual(command.bookingBranchId(),
                    command.deliveryPincode(), command.destinationAreaId(), weight.chargeableWeight(),
                    command.manualRatePerKg(), command.numberOfPackages());
        } else {
            try {
                freightCalc = freightCalculationService.calculate(
                        command.bookingBranchId(), command.deliveryPincode(), command.destinationAreaId(),
                        weight.chargeableWeight(), command.businessCustomerId(), command.declaredValue(),
                        command.numberOfPackages());
            } catch (com.courier.shared.exception.CustomerRateNotSetException noRate) {
                // "Rate Not Setup": only a TBB (credit) booking for a TBB customer may go through
                // without a rate — booked at zero charges and priced once the rate is added. The
                // server decides this; no client flag is read. Paid / To Pay / COD still need a rate.
                if (command.businessCustomerId() == null || !isTbb(paymentMode)) {
                    throw noRate;
                }
                freightCalc = freightCalculationService.unpriced(command.bookingBranchId(),
                        command.deliveryPincode(), command.destinationAreaId(), weight.chargeableWeight(),
                        command.numberOfPackages());
                rateNotSet = true;
            }
        }

        // Delivery Branch is no longer picked, decided, or even resolved at booking —
        // Manifest Creation is the only place a shipment's deliveryBranchId gets written, by
        // destination city (see ShipmentServiceImpl.attachToManifest), or never at all
        // for Direct Company Delivery. Pricing (Route/Rate's old branch-pair matching)
        // runs with no delivery branch every time now; District Level Freight (the
        // authoritative freight figure) never needed one — it keys off district, not
        // branch.
        PricingResult priced = priceIt(command.bookingBranchId(), null,
                command.pickupPincode(), command.deliveryPincode(), command.serviceTypeId(),
                command.packageTypeId(), command.paymentModeId(), weight.chargeableWeight(),
                command.declaredValue(), bookingDate, command.freightFactorOverride(),
                weight.actualWeight(), totalQuantity(items), weight.minimumChargeable());
        // Rate Not Setup: nothing rate-driven is charged — no freight, ODA, fuel, handling, FOV or
        // Charges-master lines, and no typed Rate/KG / ODA / FOV (they are rate inputs). The desk's
        // own Other / Door / Appointment / DOD-COD amounts stay as typed.
        if (rateNotSet) {
            priced = unpricedEngineResult(priced);
        }
        BigDecimal odaCharge = rateNotSet ? null : command.odaCharge();
        BigDecimal ratePerKgOverride = rateNotSet ? null : command.ratePerKgOverride();
        BigDecimal insuranceChargeOverride = rateNotSet ? null : command.insuranceChargeOverride();

        ServiceType serviceType = serviceTypeService.getById(command.serviceTypeId());

        BigDecimal otherCharges = otherChargesFor(command, freightCalc);
        BigDecimal appointmentDeliveryCharge = command.appointmentDeliveryCharge() == null
                ? BigDecimal.ZERO : command.appointmentDeliveryCharge();
        boolean insuranceApplicable = !rateNotSet && Boolean.TRUE.equals(command.insuranceApplicable());
        DeliveryType deliveryType = command.deliveryType() == null ? DeliveryType.DOOR : command.deliveryType();
        BigDecimal doorDeliveryCharge = deliveryType == DeliveryType.DOOR && command.doorDeliveryCharge() != null
                ? command.doorDeliveryCharge() : BigDecimal.ZERO;
        BigDecimal toPayCharge = toPayChargeFor(paymentMode);
        BigDecimal netAmount = netAmountWithOtherCharges(priced, otherCharges, odaCharge, bookingBranch,
                freightCalc, ratePerKgOverride, appointmentDeliveryCharge, insuranceApplicable,
                doorDeliveryCharge, toPayCharge, command.invoiceValue(), command.dodCodCharge(), insuranceChargeOverride);

        return new BookingQuote(items, weight, bookingDate, crossing, firstCrossingBranch, bookingBranch, flowType,
                msrtcDeliveryBranchId, manualShipmentNumber, ewayBillRequired, freightCalc, priced, paymentMode,
                serviceType, otherCharges, appointmentDeliveryCharge, insuranceApplicable, deliveryType,
                doorDeliveryCharge, toPayCharge, netAmount, rateNotSet, odaCharge, ratePerKgOverride,
                insuranceChargeOverride);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(CAN_BOOK)
    public ShipmentPreview preview(CreateShipmentCommand requested) {
        UUID companyId = requireCompany();
        OnBehalf onBehalf = onBehalf(requested);
        CreateShipmentCommand command = onBehalf == null ? requested
                : requested.forBookingBranch(onBehalf.branch().getId());
        BookingQuote q = quote(command, companyId, true, onBehalf);
        ShipmentCharge charge = toCharge(q.priced(), q.otherCharges(), q.odaCharge(), q.bookingBranch(),
                q.freightCalc(), q.ratePerKgOverride(), q.appointmentDeliveryCharge(), q.insuranceApplicable(),
                q.doorDeliveryCharge(), q.toPayCharge(), command.invoiceValue(), command.dodCodCharge(), q.insuranceChargeOverride());
        int packages = command.numberOfPackages() == null ? 1 : command.numberOfPackages();
        List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line> lines =
                applicableChargesCalculator.resolve(command.serviceTypeId(), q.weight().chargeableWeight(),
                        q.weight().actualWeight(), packages, command.bookingBranchId(), q.msrtcDeliveryBranchId(),
                        charge.getFreight());
        Boolean walletSufficient = null;
        BigDecimal walletAvailable = null;
        // A hub has no wallet: the preview shows no balance for it.
        if (q.paymentMode().isCollectAtBooking() && !walletService.walletNotApplicable(command.bookingBranchId())) {
            walletAvailable = walletOf(command.bookingBranchId(), onBehalf != null).getAvailableBalance();
            walletSufficient = walletAvailable.compareTo(q.netAmount()) >= 0;
        }
        return new ShipmentPreview(q.weight().actualWeight(), q.weight().volumetricWeight(),
                q.weight().chargeableWeight(), q.freightCalc().destinationCityName(),
                q.freightCalc().weightSlabLabel(), q.freightCalc().ratePerKg(), q.ewayBillRequired(),
                walletSufficient, walletAvailable, new ShipmentCharges(charge, resolveRouteCode(charge),
                        resolveRateCode(charge), lines), q.rateNotSet());
    }

    // ------------------------------------------------------------------- Rate Not Setup

    @Override
    @Transactional
    @PreAuthorize("isAuthenticated()")
    public PendingRateOutcome applyPendingRate(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId).orElse(null);
        if (shipment == null || !shipment.isRateNotSet() || shipment.getBusinessCustomerId() == null
                || shipment.getStatus() == ShipmentStatus.CANCELLED
                || shipmentRepository.isOnLiveInvoice(companyId, shipmentId)) {
            return PendingRateOutcome.SKIPPED;
        }
        FreightCalculationResult freightCalc;
        try {
            freightCalc = freightCalculationService.calculate(shipment.getBookingBranchId(),
                    shipment.getDeliveryPincode(), shipment.getDestinationAreaId(), shipment.getChargeableWeight(),
                    shipment.getBusinessCustomerId(), shipment.getDeclaredValue(), shipment.getNumberOfPackages());
        } catch (com.courier.shared.exception.CustomerRateNotSetException stillNoRate) {
            return PendingRateOutcome.STILL_NO_RATE;
        }

        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId);
        PricingResult priced = priceIt(shipment.getBookingBranchId(), null, shipment.getPickupPincode(),
                shipment.getDeliveryPincode(), shipment.getServiceTypeId(), shipment.getPackageTypeId(),
                shipment.getPaymentModeId(), shipment.getChargeableWeight(), shipment.getDeclaredValue(),
                shipment.getBookingDate(), null, shipment.getActualWeight(), totalQuantity(items),
                STORED_WEIGHT_FINAL);
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(shipmentId, companyId).orElse(null);
        Map<String, Object> before = snapshot(shipment, stored);
        ShipmentMoneyPlanner.MoneyState moneyBefore = stored == null ? null
                : moneyState(shipment, stored, mode, companyId);
        // Booked without a rate, its Other Charges hold only the desk's own additions: the
        // customer's zone extras (docket, mathadi, pack, fuel, FOV) go on top, as at booking.
        BigDecimal deskOther = stored == null ? BigDecimal.ZERO : nz(stored.getOtherCharges());
        BigDecimal otherCharges = deskOther.add(nz(freightCalc.customerExtraCharges()));
        com.courier.modules.company.domain.Branch bookingBranch = bookingBranchOf(shipment);
        replaceCharges(shipment, companyId, priced, otherCharges, null, bookingBranch, freightCalc, null,
                stored == null ? null : stored.getAppointmentDeliveryCharge(), shipment.isInsuranceApplicable(),
                stored == null ? null : stored.getDoorDeliveryCharge(), toPayChargeFor(mode),
                shipment.getInvoiceValue(), stored == null ? null : stored.getDodCodCharge(), null);
        ShipmentCharge after = chargeRepository.findByShipmentIdWithinCompany(shipmentId, companyId).orElse(null);
        String moved = moneyBefore == null || after == null ? null
                : repostMoney(shipment, moneyBefore, moneyState(shipment, after, mode, companyId),
                        "Shipment " + shipment.getShipmentNumber() + " priced: customer rate added", isTbb(mode));

        shipment.setRateNotSet(false);
        shipment.setRateNotSetSince(null);
        shipmentRepository.save(shipment);
        // No amount in the description: History shows TBB money only to Company Admin, through
        // the masked field changes below.
        trailChange(shipment, "RATE_APPLIED", moved == null
                        ? "Rate applied automatically (customer rate added after booking):"
                        : "Rate applied automatically (customer rate added after booking; wallet " + moved + "):",
                before, snapshot(shipment, after));
        log.info("Shipment {} ({}) priced automatically in company {}: freight {}", shipment.getShipmentNumber(),
                shipmentId, companyId, after == null ? null : after.getFreight());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, shipmentId,
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "rateApplied", "automatic",
                        "netAmount", after == null ? "" : String.valueOf(after.getNetAmount())));
        return PendingRateOutcome.APPLIED;
    }

    // ------------------------------------------------------------------- update

    @Override
    @Transactional
    @PreAuthorize(CAN_EDIT)
    public Shipment update(UUID id, UpdateShipmentCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, command.expectedVersion());

        requireEditableNow(shipment);
        boolean bookedAtChanges = command.bookedAt() != null && command.bookedAt() != shipment.getBookedAt();
        if (bookedAtChanges) {
            requireBookedAtChangeable(shipment, command.bookedAt());
        }
        if (!shipment.isEditable()) {
            // Past BOOKED the shipment is routed on manifests: its route stays as it is, and a
            // payment mode change is limited to the switches whose money we can re-post.
            if (!Objects.equals(command.pickupPincode(), shipment.getPickupPincode())
                    || !Objects.equals(command.deliveryPincode(), shipment.getDeliveryPincode())) {
                throw new BusinessRuleException(("Shipment %s is %s: its pickup / delivery pincode cannot change "
                        + "any more, it is already routed on manifests.")
                        .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
            }
            if (!Objects.equals(command.paymentModeId(), shipment.getPaymentModeId())) {
                requireSwitchable(paymentModeService.getById(shipment.getPaymentModeId()),
                        paymentModeService.getById(command.paymentModeId()));
            }
        }
        Map<String, Object> before = snapshot(shipment, companyId);
        ShipmentCharge chargeBefore = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        PaymentMode modeBefore = paymentModeService.getById(shipment.getPaymentModeId());
        ShipmentMoneyPlanner.MoneyState moneyBefore = chargeBefore == null ? null
                : moneyState(shipment, chargeBefore, modeBefore, companyId);
        BigDecimal[] billedBefore = billed(chargeBefore);

        // Charges are an admin-only edit after booking: anyone else's edit keeps every charge
        // input exactly as booked (and the admin's Rate/KG, if any) and only re-derives from
        // the changed weight/route. The admin changes Rate/KG through updateRatePerKg.
        boolean chargesPinned = !SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN);
        if (chargesPinned) {
            ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
            if (stored != null) {
                command = pinCharges(command, stored);
            }
        }

        boolean ewayBillWasRequired = shipment.isEwayBillRequired();
        EwayBillService.ShipmentEwayBillContext ewayBillBefore = ewayBillWasRequired && command.ewayBill() == null
                ? ewayBillContext(shipment, itemRepository.findAllByShipmentIdWithinCompany(id, companyId),
                        invoiceRepository.findAllByShipmentIdWithinCompany(id, companyId), null) : null;

        List<ShipmentItem> items = buildItems(command.items(), command.actualWeight(),
                command.length(), command.width(), command.height());
        WeightSummary weight = summariseWeight(items, shipment.getBusinessCustomerId());
        requireWithinPackageTypeCeiling(command.packageTypeId(), weight.actualWeight());

        LocalDate bookingDate = command.bookingDate() == null ? shipment.getBookingDate() : command.bookingDate();

        // A null invoiceValue means "unchanged", never "clear it" — wiping it would also
        // drop the FOV charge and the E-Way Bill flag.
        BigDecimal invoiceValue = command.invoiceValue() != null
                ? command.invoiceValue() : shipment.getInvoiceValue();
        boolean invoiceValueUnchanged = invoiceValue == null
                ? shipment.getInvoiceValue() == null
                : shipment.getInvoiceValue() != null && invoiceValue.compareTo(shipment.getInvoiceValue()) == 0;

        // Same gate as create() — an edit that raises invoiceValue past the threshold
        // must not leave the shipment BOOKED without at least the data to attempt one.
        // An edit that leaves invoiceValue as booked (and sends no E-Way Bill data) keeps
        // ewayBillRequired frozen as booked — the Edit Shipment page has no E-Way Bill
        // fields, so re-running the gate would refuse every edit of a high-value shipment.
        boolean ewayBillRequired;
        boolean ewayBillGateRan = false;
        if (invoiceValueUnchanged && command.ewayBill() == null) {
            ewayBillRequired = shipment.isEwayBillRequired();
        } else {
            ewayBillRequired = ewayBillService.isRequired(invoiceValue);
            ewayBillService.requireBookingData(invoiceValue, command.ewayBill());
            ewayBillGateRan = true;
        }
        // Lines an edit sends without any GST data keep what they were booked with.
        carryOverItemGst(itemRepository.findAllByShipmentIdWithinCompany(id, companyId), items);
        if (ewayBillGateRan) {
            requireHsnForEwayBill(ewayBillRequired, command.ewayBill(), items);
        }

        // A booking made at a typed Rate/KG (no TBB customer, lane without a freight row) keeps
        // that stored rate when the edit sends none.
        BigDecimal storedRate = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .map(ShipmentCharge::getRatePerKgOverride).orElse(null);
        BigDecimal fallbackRate = command.ratePerKgOverride() != null ? command.ratePerKgOverride() : storedRate;
        // An edit that sends no box count keeps the booked one — a per-box customer's freight
        // is boxes x rate, so falling back to 1 would silently reprice a 5-box booking as 1.
        int packages = command.numberOfPackages() != null ? command.numberOfPackages()
                : shipment.getNumberOfPackages() != null ? shipment.getNumberOfPackages() : 1;
        // Rate Not Setup: a TBB edit whose customer (still) has no rate stays / becomes pending at
        // zero rate-driven charges, exactly as at booking.
        boolean wasRateNotSet = shipment.isRateNotSet();
        boolean rateNotSet = false;
        FreightCalculationResult freightCalc;
        try {
            freightCalc = freightForBooked(shipment.getBookingBranchId(),
                    command.deliveryPincode(), command.destinationAreaId(), weight.chargeableWeight(),
                    shipment.getBusinessCustomerId(), command.declaredValue(), packages, fallbackRate);
        } catch (com.courier.shared.exception.CustomerRateNotSetException noRate) {
            if (shipment.getBusinessCustomerId() == null || !isTbb(paymentModeService.getById(command.paymentModeId()))) {
                throw noRate;
            }
            freightCalc = freightCalculationService.unpriced(shipment.getBookingBranchId(), command.deliveryPincode(),
                    command.destinationAreaId(), weight.chargeableWeight(), packages);
            rateNotSet = true;
        }
        BigDecimal rateOverride = rateNotSet ? null
                : command.ratePerKgOverride() == null && MANUAL_RATE_LABEL.equals(freightCalc.weightSlabLabel())
                ? storedRate : command.ratePerKgOverride();
        // Pending (or just priced) by this edit: ODA is the rate's own, never a stored/typed 0.
        BigDecimal odaChargeInput = rateNotSet || wasRateNotSet ? null : command.odaCharge();

        // No delivery branch to resolve any more — pricing runs with none, same as
        // create(). A BOOKED shipment's deliveryBranchId stays whatever it already was
        // (always null pre-Load-Sheet, since isEditable() only allows this method to run
        // before any manifest has touched the shipment).
        PricingResult priced = priceIt(shipment.getBookingBranchId(), null,
                command.pickupPincode(), command.deliveryPincode(), command.serviceTypeId(),
                command.packageTypeId(), command.paymentModeId(), weight.chargeableWeight(),
                command.declaredValue(), bookingDate, command.freightFactorOverride(),
                weight.actualWeight(), totalQuantity(items), weight.minimumChargeable());
        if (rateNotSet) {
            priced = unpricedEngineResult(priced);
        }

        ServiceType serviceType = serviceTypeService.getById(command.serviceTypeId());

        shipment.setToCity(freightCalc.destinationCityName());
        shipment.setPickupPincode(command.pickupPincode());
        shipment.setDeliveryPincode(command.deliveryPincode());
        shipment.setDestinationAreaId(command.destinationAreaId());
        shipment.setSenderName(command.senderName());
        shipment.setSenderAddress(command.senderAddress());
        shipment.setSenderContact(command.senderContact());
        shipment.setReceiverName(command.receiverName());
        shipment.setReceiverAddress(command.receiverAddress());
        shipment.setReceiverContact(command.receiverContact());
        shipment.setServiceTypeId(command.serviceTypeId());
        shipment.setPackageTypeId(command.packageTypeId());
        shipment.setPaymentModeId(command.paymentModeId());
        shipment.setShipmentType(command.shipmentType());
        shipment.setBookingDate(bookingDate);
        shipment.setExpectedDeliveryDate(expectedDeliveryDate(bookingDate, serviceType));
        shipment.setActualWeight(weight.actualWeight());
        shipment.setVolumetricWeight(weight.volumetricWeight());
        shipment.setChargeableWeight(weight.chargeableWeight());
        shipment.setDeclaredValue(command.declaredValue());
        shipment.setNumberOfPackages(packages);
        shipment.setRemarks(command.remarks());
        shipment.setInvoiceValue(invoiceValue);
        shipment.setEwayBillRequired(ewayBillRequired);
        shipment.setAppointmentDelivery(Boolean.TRUE.equals(command.appointmentDelivery()));
        shipment.setAppointmentDate(command.appointmentDate());
        shipment.setAppointmentTimeSlot(command.appointmentTimeSlot());
        boolean insuranceApplicable = !rateNotSet && Boolean.TRUE.equals(command.insuranceApplicable());
        shipment.setInsuranceApplicable(insuranceApplicable);
        shipment.setRateNotSet(rateNotSet);
        shipment.setRateNotSetSince(rateNotSet
                ? (wasRateNotSet && shipment.getRateNotSetSince() != null ? shipment.getRateNotSetSince() : Instant.now())
                : null);
        DeliveryType deliveryType = command.deliveryType() == null ? DeliveryType.DOOR : command.deliveryType();
        shipment.setDeliveryType(deliveryType);
        if (bookedAtChanges) {
            shipment.setBookedAt(command.bookedAt());
        }
        if (ewayBillRequired || command.gst() != null || command.ewayBill() != null) {
            applyPartyGst(shipment, command.gst(), command.ewayBill(), true);
        }
        shipment.applyInvariants();
        Shipment saved = shipmentRepository.save(shipment);
        List<ShipmentInvoice> invoices = reconcileInvoices(saved, companyId, command.gst(), command.ewayBill(),
                invoiceValue);
        linkItemsToInvoices(items, command.items(), invoices);

        if (ewayBillRequired && ewayBillBefore != null) {
            // The Edit Shipment page has no E-Way Bill fields: a waiting bill takes over what changed.
            ewayBillService.refreshForShipment(saved.getId(), ewayBillBefore,
                    ewayBillContext(saved, items, invoices, null));
        } else if (ewayBillRequired) {
            ewayBillService.generatePartAForShipment(saved.getId(), command.ewayBill(),
                    ewayBillContext(saved, items, invoices, command.ewayBill()));
        } else if (command.ewayBill() != null) {
            ewayBillService.upsertForShipment(saved.getId(), command.ewayBill());
        } else if (ewayBillWasRequired) {
            ewayBillService.noLongerRequired(saved.getId());
        }

        // An edit by anyone but Company Admin keeps the booked Other Charges (pinCharges), which
        // already hold a TBB customer's zone extras — never add them again here.
        BigDecimal otherCharges = command.otherCharges() == null ? BigDecimal.ZERO : command.otherCharges();
        // A pending shipment priced by this edit: its Other Charges never held the customer's zone
        // extras (there was no rate at booking), so they go on top here, as at a priced booking.
        if (wasRateNotSet && !rateNotSet) {
            otherCharges = otherCharges.add(nz(freightCalc.customerExtraCharges()));
        }
        BigDecimal appointmentDeliveryCharge = command.appointmentDeliveryCharge() == null
                ? BigDecimal.ZERO : command.appointmentDeliveryCharge();
        BigDecimal doorDeliveryCharge = deliveryType == DeliveryType.DOOR && command.doorDeliveryCharge() != null
                ? command.doorDeliveryCharge() : BigDecimal.ZERO;
        BigDecimal toPayCharge = toPayChargeFor(paymentModeService.getById(command.paymentModeId()));
        com.courier.modules.company.domain.Branch bookingBranch =
                bookingBranchOf(shipment);

        itemRepository.deleteAllByShipmentIdAndCompanyId(saved.getId(), companyId);
        persistItems(saved, companyId, items);
        // DOD/COD Ch. is typed only at booking; an edit keeps the stored figure.
        BigDecimal dodCodCharge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                .map(ShipmentCharge::getDodCodCharge).orElse(BigDecimal.ZERO);
        replaceCharges(saved, companyId, priced, otherCharges, odaChargeInput, bookingBranch, freightCalc,
                rateOverride, appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge,
                invoiceValue, dodCodCharge, null);

        String moved = null;
        ShipmentCharge chargeAfter = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId).orElse(null);
        if (moneyBefore != null && chargeAfter != null) {
            requireNotInvoiced(saved, companyId, billedBefore, chargeAfter);
            PaymentMode modeAfter = paymentModeService.getById(saved.getPaymentModeId());
            moved = repostMoney(saved, moneyBefore, moneyState(saved, chargeAfter, modeAfter, companyId),
                    "Shipment " + saved.getShipmentNumber() + " edited", isTbb(modeBefore) || isTbb(modeAfter));
        }

        trailChange(saved, "SHIPMENT_EDITED", moved == null ? "Shipment edited:" : "Shipment edited (wallet " + moved + "):",
                before, snapshot(saved, companyId));
        log.info("Shipment {} ({}) updated in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(),
                        "netAmount", netAmountWithOtherCharges(priced, otherCharges, odaChargeInput, bookingBranch,
                                freightCalc, rateOverride, appointmentDeliveryCharge, insuranceApplicable,
                                doorDeliveryCharge, toPayCharge, invoiceValue, dodCodCharge, null)
                                .toPlainString()));

        return saved;
    }

    private static UpdateShipmentCommand pinCharges(UpdateShipmentCommand c, ShipmentCharge stored) {
        return new UpdateShipmentCommand(c.expectedVersion(), c.pickupPincode(), c.deliveryPincode(),
                c.senderName(), c.senderAddress(), c.senderContact(), c.receiverName(), c.receiverAddress(),
                c.receiverContact(), c.serviceTypeId(), c.packageTypeId(), c.paymentModeId(), c.shipmentType(),
                c.bookingDate(), c.declaredValue(), c.numberOfPackages(), c.remarks(),
                stored.getOtherCharges(), stored.getOdaCharge(), c.freightFactorOverride(), c.items(),
                c.actualWeight(), c.length(), c.width(), c.height(), c.invoiceValue(), c.ewayBill(),
                c.destinationAreaId(), stored.getRatePerKgOverride(), c.appointmentDelivery(),
                c.appointmentDate(), c.appointmentTimeSlot(), stored.getAppointmentDeliveryCharge(),
                c.insuranceApplicable(), c.deliveryType(), stored.getDoorDeliveryCharge(), c.gst(), c.bookedAt());
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment updateRatePerKg(UUID id, Long expectedVersion, BigDecimal ratePerKg, BigDecimal actualWeight) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, expectedVersion);
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        BigDecimal[] w = planWeight(shipment, actualWeight);
        ShipmentCharge recalculated = recalculateAtRate(shipment, stored, companyId, ratePerKg, w[0], w[1]);
        // copyCharge drops the typed rate only when the freight was priced per box.
        if (ratePerKg != null && recalculated.getRatePerKgOverride() == null) {
            throw new BusinessRuleException("Rate per KG does not apply to a per-box booking.");
        }
        Map<String, Object> before = snapshot(shipment, stored);
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        ShipmentMoneyPlanner.MoneyState moneyBefore = moneyState(shipment, stored, mode, companyId);
        BigDecimal[] billedBefore = billed(stored);

        BigDecimal previousNet = stored.getNetAmount();
        BigDecimal previousWeight = shipment.getChargeableWeight();
        if (actualWeight != null) {
            List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(id, companyId);
            BigDecimal oldActual = shipment.getActualWeight();
            for (int i = 0; i < items.size(); i++) {
                ShipmentItem item = items.get(i);
                if (oldActual != null && oldActual.signum() > 0) {
                    item.setWeight(item.getWeight().multiply(w[0]).divide(oldActual, 3, java.math.RoundingMode.HALF_UP));
                } else if (i == 0) {
                    item.setWeight(w[0]);
                }
            }
            itemRepository.saveAll(items);
            shipment.setActualWeight(w[0]);
            shipment.setChargeableWeight(w[1]);
        }
        copyChargeValues(recalculated, stored);
        chargeRepository.save(stored);
        requireNotInvoiced(shipment, companyId, billedBefore, stored);
        String moved = repostMoney(shipment, moneyBefore, moneyState(shipment, stored, mode, companyId),
                "Shipment " + shipment.getShipmentNumber() + " weight / Rate per kg changed", isTbb(mode));

        log.info("Shipment {} ({}) weight/rate edited (weight {}, Rate/KG {}) by {}", shipment.getShipmentNumber(), id,
                w[1], recalculated.getRatePerKgOverride(), currentActor());
        trailChange(shipment, "SHIPMENT_WEIGHT_RATE_CHANGED", moved == null ? "Weight / Rate per kg changed:"
                : "Weight / Rate per kg changed (wallet " + moved + "):", before, snapshot(shipment, stored));
        Map<String, Object> audit = new java.util.HashMap<>();
        audit.put("shipmentNumber", shipment.getShipmentNumber());
        audit.put("ratePerKg", String.valueOf(recalculated.getRatePerKgOverride()));
        audit.put("previousChargeableWeight", String.valueOf(previousWeight));
        audit.put("chargeableWeight", w[1].toPlainString());
        audit.put("previousNetAmount", String.valueOf(previousNet));
        audit.put("netAmount", stored.getNetAmount().toPlainString());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id, audit);
        return shipmentRepository.save(shipment);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public ShipmentCharges previewRatePerKg(UUID id, BigDecimal ratePerKg, BigDecimal actualWeight) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        BigDecimal[] w = planWeight(shipment, actualWeight);
        ShipmentCharge preview = recalculateAtRate(shipment, stored, companyId, ratePerKg, w[0], w[1]);
        List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line> lines =
                applicableChargesCalculator.resolve(shipment.getServiceTypeId(), w[1],
                        w[0], shipment.getNumberOfPackages(),
                        shipment.getBookingBranchId(), shipment.getDeliveryBranchId(), preview.getFreight());
        return new ShipmentCharges(preview, resolveRouteCode(preview), resolveRateCode(preview), lines);
    }

    /** {actual, chargeable} for an admin weight edit; null keeps the booked weights. */
    private BigDecimal[] planWeight(Shipment shipment, BigDecimal newActual) {
        if (newActual == null) {
            return new BigDecimal[] {shipment.getActualWeight(), shipment.getChargeableWeight()};
        }
        if (newActual.signum() <= 0) {
            throw new BusinessRuleException("Weight must be greater than zero.");
        }
        BigDecimal actual = WeightCalculator.normalise(newActual);
        BigDecimal volumetric = shipment.getVolumetricWeight() == null ? BigDecimal.ZERO : shipment.getVolumetricWeight();
        BigDecimal minimum = minimumChargeableFor(shipment.getBusinessCustomerId());
        return new BigDecimal[] {actual, ChargeableWeightCalculator.calculate(actual, volumetric, minimum)};
    }

    /** A fresh, unsaved charge for {@code shipment} at {@code ratePerKg} (null keeps the booked
     *  Rate/KG) and the given weights — every other input is the booked value. Any status except
     *  CANCELLED: admins correct weight and rate after the fact. */
    private ShipmentCharge recalculateAtRate(Shipment shipment, ShipmentCharge stored, UUID companyId,
                                             BigDecimal ratePerKg, BigDecimal actualWeight,
                                             BigDecimal chargeableWeight) {
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled; its charges cannot be changed."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (ratePerKg != null && ratePerKg.signum() <= 0) {
            throw new BusinessRuleException("Rate/KG must be greater than zero.");
        }
        BigDecimal rate = ratePerKg == null ? stored.getRatePerKgOverride()
                : ratePerKg.setScale(2, java.math.RoundingMode.HALF_UP);
        return recalculate(shipment, stored, companyId, shipment.getPaymentModeId(), rate,
                stored.getToPayCharge(), actualWeight, chargeableWeight);
    }

    /** A fresh, unsaved charge for {@code shipment} priced under {@code paymentModeId}, with an
     *  explicit Rate/KG override (null keeps the slab rate) and To-Pay charge. */
    private ShipmentCharge recalculate(Shipment shipment, ShipmentCharge stored, UUID companyId,
                                       UUID paymentModeId, BigDecimal ratePerKgOverride,
                                       BigDecimal toPayCharge) {
        return recalculate(shipment, stored, companyId, paymentModeId, ratePerKgOverride, toPayCharge,
                shipment.getActualWeight(), shipment.getChargeableWeight());
    }

    private ShipmentCharge recalculate(Shipment shipment, ShipmentCharge stored, UUID companyId,
                                       UUID paymentModeId, BigDecimal ratePerKgOverride,
                                       BigDecimal toPayCharge, BigDecimal actualWeight,
                                       BigDecimal chargeableWeight) {
        List<ShipmentItem> items = itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        FreightCalculationResult freightCalc = freightForBooked(shipment.getBookingBranchId(),
                shipment.getDeliveryPincode(), shipment.getDestinationAreaId(), chargeableWeight,
                shipment.getBusinessCustomerId(), shipment.getDeclaredValue(), shipment.getNumberOfPackages(),
                ratePerKgOverride);
        PricingResult priced = priceIt(shipment.getBookingBranchId(), null,
                shipment.getPickupPincode(), shipment.getDeliveryPincode(), shipment.getServiceTypeId(),
                shipment.getPackageTypeId(), paymentModeId, chargeableWeight,
                shipment.getDeclaredValue(), shipment.getBookingDate(), stored.getAppliedFreightFactor(),
                actualWeight, totalQuantity(items), STORED_WEIGHT_FINAL);
        com.courier.modules.company.domain.Branch bookingBranch =
                bookingBranchOf(shipment);
        ShipmentCharge fresh = toCharge(priced, stored.getOtherCharges(), stored.getOdaCharge(), bookingBranch,
                freightCalc, ratePerKgOverride,
                stored.getAppointmentDeliveryCharge(), shipment.isInsuranceApplicable(),
                stored.getDoorDeliveryCharge(), toPayCharge, shipment.getInvoiceValue(), stored.getDodCodCharge(), null);
        fresh.setShipmentId(shipment.getId());
        fresh.setCompanyId(companyId);
        return fresh;
    }

    // ------------------------------------------------- edit at any status, money re-posted

    /** BOOKED: anyone allowed to edit. Later: a company admin only. Cancelled: nobody. */
    private void requireEditableNow(Shipment shipment) {
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("Shipment %s is cancelled and cannot be edited."
                    .formatted(shipment.getShipmentNumber()));
        }
        if (!shipment.isEditable() && !SecurityUtils.requireCurrentUser().hasRole(Roles.COMPANY_ADMIN)) {
            throw new BusinessRuleException(("Shipment %s can only be edited while BOOKED; after that only a "
                    + "company admin can edit it.").formatted(shipment.getShipmentNumber()));
        }
    }

    /**
     * Who may change Booked at from the shipment page: anyone who may edit shipments, plus
     * the staff of the booking branch/hub (branch, else hub - like a pickup manifest), who
     * must be able to fix their own booking without full edit rights.
     */
    @Override
    @Transactional
    @PreAuthorize(READERS)
    public Shipment changeBookedAt(UUID id, BookedAt bookedAt, Long expectedVersion) {
        UUID companyId = requireCompany();
        if (bookedAt == null) {
            throw new BusinessRuleException("Choose Hub or Customer.");
        }
        Shipment shipment = loadOrThrow(id, companyId);
        requireMayChangeBookedAt(shipment);
        requireCurrentVersion(shipment, expectedVersion);
        if (bookedAt == shipment.getBookedAt()) {
            return shipment;
        }
        requireBookedAtChangeable(shipment, bookedAt);
        BookedAt previous = shipment.getBookedAt();
        shipment.setBookedAt(bookedAt);
        Shipment saved = shipmentRepository.save(shipment);

        String remark = "Booked at changed to " + (bookedAt == BookedAt.CUSTOMER ? "Customer" : "Hub");
        // Not appendHistory: that also records a STATUS_<x> activity ("Shipment ... booked"), which
        // would read as a status change. branchId stays null like the other BOOKED rows. The row
        // keeps status == previousStatus, so Track / public tracking skip it as a step.
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(saved.getId())
                .status(saved.getStatus())
                .previousStatus(saved.getStatus())
                .remarks(remark)
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);
        trail(EntityActivityRecorder.SHIPMENT, saved.getId(), "BOOKED_AT_CHANGED",
                remark + " for shipment " + saved.getShipmentNumber(),
                Map.of("bookedAt", String.valueOf(previous)), Map.of("bookedAt", bookedAt.name()));
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "bookedAt", bookedAt.name()));
        return saved;
    }

    private void requireMayChangeBookedAt(Shipment shipment) {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)
                || (ticks != null && ticks.can("shipment-search", "UPDATE"))) {
            return;
        }
        // The booking branch/hub's desk staff only (Shipment Search or a booking screen ticked):
        // drivers, viewers and customer users of that hub are refused.
        boolean deskStaff = ticks != null && ticks.canAny("shipment-search:READ", "booking:CREATE",
                "quick-booking:CREATE", "business-booking:CREATE", "consignment-booking:CREATE");
        var me = deskStaff ? userService.getCurrent() : null;
        // Some users are assigned a hub only, with no branch.
        UUID own = me == null ? null : me.getBranchId() != null ? me.getBranchId() : me.getHubId();
        if (own == null || !own.equals(shipment.originBranchId())) {
            throw new BusinessRuleException(
                    "You can change Booked at only for shipments booked at your own branch or hub.");
        }
    }

    private void requireBookedAtChangeable(Shipment shipment, BookedAt requested) {
        if (shipment.getStatus() != ShipmentStatus.BOOKED || shipment.getManifestId() != null) {
            throw new BusinessRuleException("Booked at can only change while the shipment is booked and on no manifest.");
        }
        if (requested == BookedAt.CUSTOMER) {
            // Credited as already at the hub (an on-behalf booking): it cannot go back to the customer.
            if (shipment.getBookingCommissionCreditedAt() != null) {
                throw new BusinessRuleException("Commission already credited; Booked at can't change to Customer.");
            }
            if (shipment.getFlowType() == FlowType.MSRTC) {
                throw new BusinessRuleException("Booked at Customer is only for hub bookings.");
            }
            requireHubBooking(branchService.getById(shipment.originBranchId()));
        }
    }

    /** The shipment's booking branch. For one a hub booked on its behalf, the booking hub's own desk
     *  (and Company Admin) read it without the own-branch visibility check, so they can still edit,
     *  reprice and cancel it. Anyone else goes through {@code getById} as for any shipment: the chosen
     *  branch's own users see it, other branches get a 404. */
    private com.courier.modules.company.domain.Branch bookingBranchOf(Shipment shipment) {
        return shipment.getBookedByBranchId() != null && isCallerAtHub(shipment.getBookedByBranchId())
                ? branchService.getByIdInCompany(shipment.getBookingBranchId())
                : branchService.getById(shipment.getBookingBranchId());
    }

    /** Platform user, Company Admin, or a user placed at this branch (branch, else assigned hub). */
    private boolean isCallerAtHub(UUID hubId) {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return true;
        }
        var me = userService.getCurrent();
        UUID own = me == null ? null : me.getBranchId() != null ? me.getBranchId() : me.getHubId();
        return hubId.equals(own);
    }

    private static void requireHubBooking(com.courier.modules.company.domain.Branch bookingBranch) {
        if (bookingBranch.getBranchType() != com.courier.modules.company.domain.BranchType.HUB) {
            throw new BusinessRuleException("Booked at Customer is only for hub bookings.");
        }
    }

    /** {net, GST} of a charge row, for the invoice check; nulls when there is none. */
    private static BigDecimal[] billed(ShipmentCharge charge) {
        return charge == null ? new BigDecimal[] {null, null} : new BigDecimal[] {charge.getNetAmount(), charge.getGstAmount()};
    }

    /** A shipment on a live customer invoice keeps its amount: that invoice copied it. */
    private void requireNotInvoiced(Shipment shipment, UUID companyId, BigDecimal[] billedBefore, ShipmentCharge after) {
        boolean amountChanged = !sameAmount(billedBefore[0], after.getNetAmount())
                || !sameAmount(billedBefore[1], after.getGstAmount());
        if (amountChanged && shipmentRepository.isOnLiveInvoice(companyId, shipment.getId())) {
            throw new BusinessRuleException(("Shipment %s is on a customer invoice, so its amount cannot change. "
                    + "Cancel that invoice first, then edit the shipment.").formatted(shipment.getShipmentNumber()));
        }
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private ShipmentMoneyPlanner.MoneyState moneyState(Shipment s, ShipmentCharge c, PaymentMode mode, UUID companyId) {
        boolean deliveryCredited = s.isCommissionCredited() && s.getDeliveryBranchId() != null;
        DeliveryCredits credits = deliveryCredited ? deliveryCredits(s, companyId, c) : DeliveryCredits.NONE;
        BigDecimal bookingCommission = nz(c.getCommissionOnBasicFreight()).add(nz(c.getBranchCommissionOnOtherAmount()));
        return new ShipmentMoneyPlanner.MoneyState(s.getStatus(),
                s.getDeliveryBranchId() != null && s.getDeliveryBranchId().equals(s.getCurrentLocationId()),
                mode.isCollectAtBooking(), isToPay(mode), mode.isCashOnDelivery(), c.getNetAmount(),
                s.getBookingCommissionCreditedAt() != null, bookingCommission,
                deliveryCredited, credits.drs(), credits.weight(), credits.oda());
    }

    /** Posts what an edit changed in the shipment's wallet entries; returns a short summary, or null.
     *  {@code commissionFrozen}: a TBB shipment on either side of the edit — its commission entries
     *  never move (none earned going forward, none already credited reversed). */
    private String repostMoney(Shipment s, ShipmentMoneyPlanner.MoneyState before, ShipmentMoneyPlanner.MoneyState after,
                               String reason, boolean commissionFrozen) {
        List<ShipmentMoneyPlanner.Delta> deltas = ShipmentMoneyPlanner.deltas(
                before, after, s.getBookingBranchId(), s.getDeliveryBranchId(), commissionFrozen);
        if (deltas.isEmpty()) {
            return null;
        }
        walletService.repostShipment(new com.courier.modules.finance.application.command.ShipmentRepostCommand(
                s.getShipmentNumber(), deltas.stream().map(d ->
                        new com.courier.modules.finance.application.command.ShipmentRepostCommand.Line(
                                d.category(), d.branchId(), d.amount())).toList(), reason));
        if (after.bookingCommissionCredited() && !commissionFrozen) {
            s.setBookingCommissionCreditedAmount(after.bookingCommission());
        }
        return deltas.stream().map(d -> d.category() + " " + (d.amount().signum() > 0 ? "+" : "")
                + d.amount().toPlainString()).collect(java.util.stream.Collectors.joining(", "));
    }

    private record DeliveryCredits(BigDecimal drs, BigDecimal weight, BigDecimal oda) {
        static final DeliveryCredits NONE = new DeliveryCredits(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** The delivery branch's DRS charge, delivery-weight commission and ODA amount for this
     *  shipment, at the branch's configured rates — the same figures the delivery credits use. */
    private DeliveryCredits deliveryCredits(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        int totalQty = itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                .mapToInt(ShipmentItem::getQuantity).sum();
        com.courier.modules.company.domain.Branch deliveryBranch = branchService.getById(shipment.getDeliveryBranchId());
        BigDecimal drsCharge = nz(deliveryBranch.getDrsChargePerQty()).multiply(BigDecimal.valueOf(totalQty));
        BigDecimal actualWeight = shipment.getActualWeight() == null ? BigDecimal.ZERO : shipment.getActualWeight();
        BigDecimal billableWeight = actualWeight.max(nz(deliveryBranch.getDeliveryCommissionMinWeightKg()));
        BigDecimal weightCommission = nz(deliveryBranch.getDeliveryCommissionRatePerKg()).multiply(billableWeight);
        BigDecimal branchOda = nz(deliveryBranch.getOdaChargeAmount());
        boolean hasOda = charge != null && charge.getOdaCharge() != null && charge.getOdaCharge().signum() > 0;
        return new DeliveryCredits(drsCharge, weightCommission, hasOda ? branchOda : BigDecimal.ZERO);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    // ------------------------------------------------------- payment mode switch

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment changePaymentMode(UUID id, Long expectedVersion, UUID paymentModeId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        requireCurrentVersion(shipment, expectedVersion);
        requireEditableNow(shipment);
        PaymentMode current = paymentModeService.getById(shipment.getPaymentModeId());
        PaymentMode target = paymentModeService.getById(paymentModeId);
        requireSwitchable(current, target);

        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", id));
        ShipmentCharge recalculated = recalculate(shipment, stored, companyId, target.getId(),
                stored.getRatePerKgOverride(), toPayChargeFor(target));

        BigDecimal previousNet = stored.getNetAmount();
        ShipmentMoneyPlanner.MoneyState moneyBefore = moneyState(shipment, stored, current, companyId);
        BigDecimal[] billedBefore = billed(stored);

        Map<String, Object> beforePm = snapshot(shipment, stored);
        copyChargeValues(recalculated, stored);
        chargeRepository.save(stored);
        shipment.setPaymentModeChangedFromId(current.getId());
        shipment.setPaymentModeChangedAt(Instant.now());
        shipment.setPaymentModeChangedBy(SecurityUtils.getCurrentUserId().orElse(null));
        shipment.setPaymentModeId(target.getId());
        requireNotInvoiced(shipment, companyId, billedBefore, stored);
        // Both sides move in this transaction: a booking branch that cannot cover a new PAID
        // debit refuses the whole switch, never leaving a PAID shipment undebited.
        String moved = repostMoney(shipment, moneyBefore, moneyState(shipment, stored, target, companyId),
                "Shipment " + shipment.getShipmentNumber() + " changed " + current.getName() + " to " + target.getName(),
                isTbb(current) || isTbb(target));
        Shipment saved = shipmentRepository.save(shipment);
        String direction = moved == null ? "unchanged" : moved;

        trailChange(saved, "SHIPMENT_PAYMENT_MODE_CHANGED", "Payment mode changed (" + current.getName() + " -> "
                + target.getName() + ", wallet " + direction + "):", beforePm, snapshot(saved, stored));
        log.info("Shipment {} ({}) payment mode {} -> {} by {}, wallet {}", saved.getShipmentNumber(), id,
                current.getName(), target.getName(), currentActor(), direction);
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, id,
                Map.of("shipmentNumber", saved.getShipmentNumber(),
                        "paymentModeFrom", current.getName(), "paymentModeTo", target.getName(),
                        "previousNetAmount", String.valueOf(previousNet),
                        "netAmount", stored.getNetAmount().toPlainString()));
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public com.courier.modules.shipment.api.dto.PaymentModeChangeResponse paymentModeChangeOptions(UUID id) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);
        PaymentMode current = paymentModeService.getById(shipment.getPaymentModeId());
        ShipmentCharge stored = chargeRepository.findByShipmentIdWithinCompany(id, companyId).orElse(null);
        // A hub has no wallet, so a switch never runs short of balance there.
        boolean hasWallet = !walletService.walletNotApplicable(shipment.getBookingBranchId());
        BigDecimal balance = hasWallet
                ? walletService.getForBranch(shipment.getBookingBranchId()).getAvailableBalance() : BigDecimal.ZERO;

        List<com.courier.modules.shipment.api.dto.PaymentModeChangeResponse.Target> targets = new ArrayList<>();
        if (shipment.getStatus() != ShipmentStatus.CANCELLED && stored != null && switchKind(current) != null) {
            for (PaymentMode candidate : paymentModeService.search(com.courier.modules.master.domain.MasterDataCriteria.of(
                    companyId, java.util.Set.of(com.courier.modules.master.domain.MasterStatus.ACTIVE), null),
                    org.springframework.data.domain.Pageable.unpaged()).getContent()) {
                if (!candidate.isActive() || candidate.getId().equals(current.getId())
                        || !isSwitchPair(current, candidate)) {
                    continue;
                }
                ShipmentCharge fresh;
                try {
                    fresh = recalculate(shipment, stored, companyId, candidate.getId(),
                            stored.getRatePerKgOverride(), toPayChargeFor(candidate));
                } catch (BusinessRuleException e) {
                    // Pricing config for this lane is gone since booking — the switch can't be
                    // priced, so don't offer it (the Track page must still load).
                    log.warn("Payment mode switch of shipment {} to {} not offered: {}",
                            shipment.getShipmentNumber(), candidate.getName(), e.getMessage());
                    continue;
                }
                boolean debit = candidate.isCollectAtBooking();
                // A debit moves the new net; a credit moves what the ledger holds, which is the
                // booked net for a normally-debited shipment.
                BigDecimal walletAmount = debit ? fresh.getNetAmount()
                        : current.isCollectAtBooking() ? stored.getNetAmount() : BigDecimal.ZERO;
                targets.add(new com.courier.modules.shipment.api.dto.PaymentModeChangeResponse.Target(
                        candidate.getId(), candidate.getName(), debit ? "DEBIT" : "CREDIT",
                        fresh.getNetAmount(), walletAmount, !debit || !hasWallet || balance.compareTo(walletAmount) >= 0));
            }
        }
        String fromName = shipment.getPaymentModeChangedFromId() == null ? null
                : paymentModeService.getById(shipment.getPaymentModeChangedFromId()).getName();
        return new com.courier.modules.shipment.api.dto.PaymentModeChangeResponse(
                current.getId(), current.getName(), !targets.isEmpty(),
                stored == null ? null : stored.getNetAmount(), balance,
                shipment.getPaymentModeChangedAt() != null, fromName,
                shipment.getPaymentModeChangedAt(), targets);
    }

    private static boolean isToPay(PaymentMode mode) {
        return mode.isCollectAtDelivery() && !mode.isCashOnDelivery() && !mode.isRequiresCreditAccount();
    }

    /** PAID, TO_PAY or COD — the modes whose wallet money a switch can re-post; null for TBB. */
    private static String switchKind(PaymentMode mode) {
        if (mode.isCollectAtBooking()) {
            return "PAID";
        }
        if (mode.isCashOnDelivery()) {
            return "COD";
        }
        return isToPay(mode) ? "TO_PAY" : null;
    }

    private static boolean isSwitchPair(PaymentMode from, PaymentMode to) {
        String a = switchKind(from);
        String b = switchKind(to);
        return a != null && b != null && !a.equals(b);
    }

    private static void requireSwitchable(PaymentMode from, PaymentMode to) {
        if (!isSwitchPair(from, to)) {
            throw new BusinessRuleException(
                    "Payment mode can only be switched between PAID, TO_PAY and COD (from %s to %s)."
                            .formatted(from.getName(), to.getName()));
        }
    }

    /** Copies every computed money/commission field of {@code from} onto the managed {@code to}. */
    private static void copyChargeValues(ShipmentCharge from, ShipmentCharge to) {
        to.setFreight(from.getFreight());
        to.setFuelCharge(from.getFuelCharge());
        to.setHandlingCharge(from.getHandlingCharge());
        to.setOdaCharge(from.getOdaCharge());
        to.setInsuranceCharge(from.getInsuranceCharge());
        to.setApplicableCharges(from.getApplicableCharges());
        to.setGstAmount(from.getGstAmount());
        to.setDiscountAmount(from.getDiscountAmount());
        to.setRoundOff(from.getRoundOff());
        to.setOtherCharges(from.getOtherCharges());
        to.setAppointmentDeliveryCharge(from.getAppointmentDeliveryCharge());
        to.setDoorDeliveryCharge(from.getDoorDeliveryCharge());
        to.setToPayCharge(from.getToPayCharge());
        to.setCommissionOnBasicFreight(from.getCommissionOnBasicFreight());
        to.setBranchCommissionOnOtherAmount(from.getBranchCommissionOnOtherAmount());
        to.setCompanyCommissionOnBasicFreight(from.getCompanyCommissionOnBasicFreight());
        to.setTotalCommission(from.getTotalCommission());
        to.setNetAmount(from.getNetAmount());
        to.setMatchedRouteId(from.getMatchedRouteId());
        to.setMatchedRateId(from.getMatchedRateId());
        to.setAppliedFreightFactor(from.getAppliedFreightFactor());
        to.setRatePerKgOverride(from.getRatePerKgOverride());
    }

    // --------------------------------------------------------------------- reads

    @Override
    @Transactional(readOnly = true)
    // Narrower than READERS: the three nav leaves the Menu + Permission Management
    // example names (Shipment Booking's own reads, Shipment List, Shipment Tracking) —
    // retrofit onto the permission catalogue. Every other READERS method here is
    // untouched.
    @PreAuthorize(READERS)
    public Shipment getById(UUID id) {
        return loadOrThrow(id, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Shipment getByTrackingNumber(String trackingNumber) {
        UUID companyId = requireCompany();
        return findByTrackingOrPackageId(companyId, trackingNumber)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, trackingNumber));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> bulkTrack(Collection<String> numbers) {
        return shipmentRepository.findAllByCompanyIdAndTrackingNumberInOrShipmentNumberIn(
                requireCompany(), numbers);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> bulkTrack(Collection<String> numbers, UUID parentCustomerId) {
        List<Shipment> matches = bulkTrack(numbers);
        if (parentCustomerId == null) {
            return matches;
        }
        java.util.Set<UUID> group = new java.util.HashSet<>(customerService.groupIds(parentCustomerId));
        return matches.stream().filter(s -> group.contains(s.getBusinessCustomerId())).toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DeliveryAssignment getDeliveryAssignment(UUID shipmentId) {
        return deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, requireCompany())
                .orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('SHIPMENT_READ') or hasAuthority('REPORT_READ')")
    public Page<Shipment> search(ShipmentCriteria criteria, Pageable pageable) {
        return shipmentRepository.findAll(buildSpecification(criteria), pageable);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public ShipmentSummaryStats summaryStats(ShipmentCriteria criteria) {
        // Report summary row: aggregates over every matching shipment, not just the current
        // page — unpaged on purpose. This module's data volumes are a company's own shipment
        // history, not a platform-wide table, so an in-memory reduce (matching the existing
        // netAmountsFor/deliveredAtFor "batch by id" style) is simpler than hand-written JPQL
        // aggregate queries for what stays a modest row count.
        List<Shipment> matches = shipmentRepository.findAll(buildSpecification(criteria));
        java.util.function.Predicate<UUID> hidden = tbbHidden();
        List<Shipment> shown = matches.stream().filter(s -> !hidden.test(s.getPaymentModeId())).toList();
        Map<UUID, BigDecimal> netAmounts = netAmountsFor(shown.stream().map(Shipment::getId).toList());
        BigDecimal totalAmount = shown.stream().map(s -> netAmounts.get(s.getId()))
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalWeight = matches.stream().map(Shipment::getChargeableWeight)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<ShipmentStatus, Long> statusCounts = matches.stream()
                .collect(Collectors.groupingBy(Shipment::getStatus, Collectors.counting()));
        return new ShipmentSummaryStats(matches.size(), totalWeight, totalAmount, statusCounts);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<BranchCommissionSummary> commissionSummary(ShipmentCriteria criteria) {
        java.util.function.Predicate<UUID> hidden = tbbHidden();
        List<Shipment> matches = shipmentRepository.findAll(buildSpecification(criteria)).stream()
                .filter(s -> !hidden.test(s.getPaymentModeId())).toList();
        Map<UUID, ShipmentCharge> charges = chargesFor(matches.stream().map(Shipment::getId).toList());
        // Optional lookup: a removed payment mode counts as not TBB instead of failing the report.
        UUID companyId = requireCompany();
        Map<UUID, PaymentMode> modes = new java.util.HashMap<>();
        matches.stream().map(Shipment::getPaymentModeId).filter(Objects::nonNull).distinct().forEach(id ->
                paymentModeService.findByIdUnguarded(companyId, id).ifPresent(m -> modes.put(id, m)));
        java.util.function.Predicate<Shipment> earns = earnsBranchCommission(modes);
        return matches.stream()
                .filter(s -> charges.containsKey(s.getId()))
                .collect(Collectors.groupingBy(Shipment::getBookingBranchId))
                .entrySet().stream()
                .map(e -> {
                    List<ShipmentCharge> branchCharges = e.getValue().stream()
                            .map(s -> charges.get(s.getId())).toList();
                    // The branch's own commission lines leave out TBB it never receives.
                    List<ShipmentCharge> earning = e.getValue().stream().filter(earns)
                            .map(s -> charges.get(s.getId())).toList();
                    return new BranchCommissionSummary(
                            e.getKey(),
                            branchCharges.size(),
                            sum(branchCharges, ShipmentCharge::getNetAmount),
                            sum(earning, ShipmentCharge::getCommissionOnBasicFreight),
                            sum(earning, ShipmentCharge::getBranchCommissionOnOtherAmount),
                            sum(branchCharges, ShipmentCharge::getCompanyCommissionOnBasicFreight),
                            sum(earning, ShipmentCharge::getTotalCommission));
                })
                .sorted(Comparator.comparing(BranchCommissionSummary::totalCommission).reversed())
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<com.courier.modules.shipment.domain.CommissionLedgerRow> commissionLedger(ShipmentCriteria criteria) {
        List<Shipment> matches = shipmentRepository.findAll(buildSpecification(criteria)).stream()
                .filter(s -> s.getStatus() != ShipmentStatus.CANCELLED)
                .toList();
        Map<UUID, ShipmentCharge> charges = chargesFor(matches.stream().map(Shipment::getId).toList());
        Map<UUID, PaymentMode> modes = matches.stream().map(Shipment::getPaymentModeId).distinct()
                .collect(Collectors.toMap(id -> id, paymentModeService::getById));
        Map<UUID, Boolean> instant = matches.stream().map(Shipment::getBookingBranchId).distinct()
                .collect(Collectors.toMap(id -> id, branchService::instantCommissionOf));
        List<com.courier.modules.shipment.domain.CommissionLedgerRow> rows = new ArrayList<>();
        for (Shipment s : matches) {
            ShipmentCharge charge = charges.get(s.getId());
            if (charge == null) {
                continue;
            }
            PaymentMode mode = modes.get(s.getPaymentModeId());
            boolean credited = s.getBookingCommissionCreditedAt() != null;
            BigDecimal commission = credited && s.getBookingCommissionCreditedAmount() != null
                    ? s.getBookingCommissionCreditedAmount()
                    : charge.getCommissionOnBasicFreight().add(charge.getBranchCommissionOnOtherAmount());
            if (commission.compareTo(BigDecimal.ZERO) <= 0 || (!credited && !instant.get(s.getBookingBranchId()))
                    || (!credited && isTbb(mode))) {
                // A TBB shipment is never pending; one credited before the rule stays listed.
                continue;
            }
            String trigger = commissionCreditTrigger();
            String awaiting = credited ? null
                    : "DELIVERED".equals(trigger) || (mode.isCollectAtDelivery() && !"HUB_IN_SCAN".equals(trigger)) ? "Delivery"
                    : "HUB_IN_SCAN".equals(trigger) ? "In scan at hub / delivery branch"
                    : "In scan at delivery branch";
            rows.add(new com.courier.modules.shipment.domain.CommissionLedgerRow(
                    s.getId(), s.getShipmentNumber(), s.getBookingDate(), s.getBookingBranchId(), s.getStatus(), mode.getName(),
                    commission, credited, s.getBookingCommissionCreditedAt(), awaiting));
        }
        rows.sort(Comparator.comparing(com.courier.modules.shipment.domain.CommissionLedgerRow::credited)
                .thenComparing(com.courier.modules.shipment.domain.CommissionLedgerRow::shipmentNumber).reversed());
        return rows;
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public void creditPendingCommission(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("A cancelled shipment earns no commission.");
        }
        if (shipment.getBookingCommissionCreditedAt() != null) {
            throw new BusinessRuleException("Commission for this shipment is already credited.");
        }
        if (isTbbNow(shipment)) {
            throw new BusinessRuleException("No commission on TBB shipments.");
        }
        ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipmentId));
        BigDecimal commission = eligibleBranchCommission(shipment.getBookingBranchId(), charge);
        if (commission.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessRuleException("This shipment has no branch commission to credit.");
        }
        stampBookingCommission(shipment, commission);
        eventPublisher.publishEvent(new ShipmentEvent.InScanCommissionEarned(
                shipment.getId(), companyId, shipment.getBookingBranchId(), shipment.getShipmentNumber(),
                commission, Instant.now()));
        log.info("Commission {} for shipment {} credited manually by {}", commission,
                shipment.getShipmentNumber(), currentActor());
        auditService.record(AuditAction.SHIPMENT_UPDATED, ENTITY, shipmentId,
                Map.of("shipmentNumber", shipment.getShipmentNumber(),
                        "commissionCredited", commission.toPlainString()));
        trail(EntityActivityRecorder.SHIPMENT, shipmentId, "SHIPMENT_COMMISSION_CREDITED",
                "Branch commission credited manually: " + shipment.getShipmentNumber(),
                null, Map.of("commission", commission));
    }

    private static BigDecimal sum(List<ShipmentCharge> charges, java.util.function.Function<ShipmentCharge, BigDecimal> field) {
        return charges.stream().map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<BranchPerformanceSummary> branchPerformance(ShipmentCriteria criteria) {
        List<Shipment> matches = shipmentRepository.findAll(buildSpecification(criteria));
        java.util.function.Predicate<UUID> hidden = tbbHidden();
        Map<UUID, BigDecimal> netAmounts = netAmountsFor(matches.stream()
                .filter(s -> !hidden.test(s.getPaymentModeId())).map(Shipment::getId).toList());
        return matches.stream()
                .collect(Collectors.groupingBy(Shipment::getBookingBranchId))
                .entrySet().stream()
                .map(e -> {
                    List<Shipment> branchShipments = e.getValue();
                    Map<ShipmentStatus, Long> statusCounts = branchShipments.stream()
                            .collect(Collectors.groupingBy(Shipment::getStatus, Collectors.counting()));
                    long delivered = statusCounts.getOrDefault(ShipmentStatus.DELIVERED, 0L);
                    long returned = statusCounts.getOrDefault(ShipmentStatus.RETURNED, 0L);
                    long cancelled = statusCounts.getOrDefault(ShipmentStatus.CANCELLED, 0L);
                    long total = branchShipments.size();
                    BigDecimal weight = branchShipments.stream().map(Shipment::getChargeableWeight)
                            .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal amount = branchShipments.stream()
                            .filter(s -> !hidden.test(s.getPaymentModeId()))
                            .map(s -> netAmounts.get(s.getId()))
                            .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new BranchPerformanceSummary(e.getKey(), total, delivered,
                            total - delivered - returned - cancelled, returned, cancelled, weight, amount);
                })
                .sorted(Comparator.comparing(BranchPerformanceSummary::shipmentCount).reversed())
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<VendorAuditRow> vendorAudit(ShipmentCriteria criteria) {
        return computeVendorAudit(criteria, true);
    }

    /** System path (scheduler threads, no logged-in user): company-wide, never narrowed to a
     *  caller's branch, and no authenticated lookups — a branch statement must show the same
     *  figures whoever triggers it. */
    @Override
    @PublicEndpoint("System path for scheduler threads with no logged-in user; never exposed by a controller")
    @Transactional(readOnly = true)
    public List<VendorAuditRow> vendorAuditUnguarded(ShipmentCriteria criteria) {
        return computeVendorAudit(criteria, false);
    }

    private List<VendorAuditRow> computeVendorAudit(ShipmentCriteria criteria, boolean callerScoped) {
        UUID companyId = requireCompany();
        java.time.ZoneId ist = java.time.ZoneId.of("Asia/Kolkata");
        boolean hasRange = criteria.bookingDateFrom() != null && criteria.bookingDateTo() != null;
        java.time.Instant walletFrom = hasRange ? criteria.bookingDateFrom().atStartOfDay(ist).toInstant() : null;
        java.time.Instant walletTo = hasRange
                ? criteria.bookingDateTo().plusDays(1).atStartOfDay(ist).toInstant() : null;
        List<Shipment> matches = shipmentRepository.findAll(buildSpecification(criteria, callerScoped));
        List<UUID> ids = matches.stream().map(Shipment::getId).toList();
        Map<UUID, ShipmentCharge> charges = ids.isEmpty() ? Map.of()
                : chargeRepository.findByShipmentIdIn(ids).stream()
                        .collect(Collectors.toMap(ShipmentCharge::getShipmentId, c -> c));
        Map<UUID, Long> quantities = itemRepository.findByShipmentIdIn(ids).stream()
                .collect(Collectors.groupingBy(ShipmentItem::getShipmentId,
                        Collectors.summingLong(ShipmentItem::getQuantity)));
        // A shipment can point at a payment mode that has since been removed; it then counts as
        // neither Paid nor To-Pay instead of failing the whole report. (Optional lookup, not a
        // caught exception: a throw inside this transaction would mark it rollback-only.)
        Map<UUID, PaymentMode> paymentModes = new java.util.HashMap<>();
        for (UUID modeId : matches.stream().map(Shipment::getPaymentModeId).distinct().toList()) {
            paymentModeService.findByIdUnguarded(companyId, modeId).ifPresentOrElse(
                    mode -> paymentModes.put(modeId, mode),
                    () -> log.warn("Vendor audit: payment mode {} no longer exists, its shipments are not counted as Paid/To-Pay", modeId));
        }

        Map<UUID, List<Shipment>> byBookingBranch = matches.stream()
                .collect(Collectors.groupingBy(Shipment::getBookingBranchId));
        Map<UUID, List<Shipment>> byDeliveryBranch = matches.stream()
                .filter(s -> s.getStatus() == ShipmentStatus.DELIVERED && s.getDeliveryBranchId() != null)
                .collect(Collectors.groupingBy(Shipment::getDeliveryBranchId));

        Map<UUID, BigDecimal> drsRates = new java.util.HashMap<>();
        byDeliveryBranch.keySet().forEach(branchId ->
                drsRates.put(branchId, callerScoped ? branchService.drsChargePerQtyOf(branchId)
                        : branchService.drsChargePerQtyOfUnguarded(companyId, branchId)));

        Set<UUID> branchIds = new java.util.HashSet<>(byBookingBranch.keySet());
        branchIds.addAll(byDeliveryBranch.keySet());

        // ODA and Other charges are a TBB customer's charges too: left out for a non-admin.
        java.util.function.Predicate<UUID> tbbHidden = tbbHidden();
        java.util.function.Predicate<Shipment> earns = earnsBranchCommission(paymentModes);
        return branchIds.stream().map(branchId -> {
            List<Shipment> booked = byBookingBranch.getOrDefault(branchId, List.of());
            List<Shipment> bookedShown = booked.stream().filter(s -> !tbbHidden.test(s.getPaymentModeId())).toList();
            List<Shipment> delivered = byDeliveryBranch.getOrDefault(branchId, List.of());

            List<Shipment> paid = booked.stream()
                    .filter(s -> paymentModes.containsKey(s.getPaymentModeId())
                            && paymentModes.get(s.getPaymentModeId()).isCollectAtBooking()).toList();
            List<Shipment> topay = booked.stream()
                    .filter(s -> paymentModes.containsKey(s.getPaymentModeId())
                            && paymentModes.get(s.getPaymentModeId()).isCollectAtDelivery()).toList();

            BigDecimal paidAmount = sumCharge(paid, charges, ShipmentCharge::getNetAmount);
            BigDecimal topayAmount = sumCharge(topay, charges, ShipmentCharge::getNetAmount);
            BigDecimal paidCommission = sumCharge(paid, charges, ShipmentCharge::getTotalCommission);
            // Only commission the branch really gets: not a TBB shipment's (owner rule 2027-01-01) unless
            // it was credited before the rule; and, from bookedShown, no TBB figure for a non-admin.
            BigDecimal bookingTotalCommission = sumCharge(bookedShown.stream().filter(earns).toList(),
                    charges, ShipmentCharge::getTotalCommission);
            BigDecimal odaCharges = sumCharge(bookedShown, charges, ShipmentCharge::getOdaCharge);
            BigDecimal otherCharges = sumCharge(bookedShown, charges, ShipmentCharge::getOtherCharges);
            long cancelledCount = booked.stream()
                    .filter(s -> s.getStatus() == ShipmentStatus.CANCELLED).count();

            BigDecimal drsRate = drsRates.getOrDefault(branchId, BigDecimal.ZERO);
            // A TBB delivery earns the branch no DRS charge. Old TBB deliveries (credited before the
            // rule) cannot be told apart here, so they are left out too; the wallet's own DRS credits
            // (drsChargeCredited) stay the exact record.
            long deliveredQty = sumQty(delivered.stream()
                    .filter(s -> !PaymentMode.isTbb(paymentModes.get(s.getPaymentModeId()))).toList(), quantities);
            BigDecimal deliveryCommission = drsRate.multiply(BigDecimal.valueOf(deliveredQty));

            WalletService.PeriodSummary wallet = hasRange
                    ? walletService.periodSummaryUnguarded(companyId, branchId, walletFrom, walletTo) : null;

            return new VendorAuditRow(branchId,
                    paid.size(), sumQty(paid, quantities), paidAmount,
                    topay.size(), sumQty(topay, quantities), topayAmount,
                    paidCommission, deliveryCommission,
                    booked.size(), delivered.size(),
                    bookingTotalCommission, deliveryCommission,
                    odaCharges, otherCharges, cancelledCount,
                    wallet == null ? null : wallet.openingBalance(),
                    wallet == null ? null : wallet.closingBalance(),
                    wallet == null ? null : Long.valueOf(wallet.rechargeCount()),
                    wallet == null ? null : wallet.rechargeAmount(),
                    wallet == null ? null : wallet.drsChargeCredited());
        })
        .sorted(Comparator.comparing(VendorAuditRow::totalBookedOrderCount).reversed())
        .toList();
    }

    private static BigDecimal sumCharge(List<Shipment> shipments, Map<UUID, ShipmentCharge> charges,
            java.util.function.Function<ShipmentCharge, BigDecimal> field) {
        return shipments.stream().map(s -> charges.get(s.getId())).filter(Objects::nonNull)
                .map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static long sumQty(List<Shipment> shipments, Map<UUID, Long> quantities) {
        return shipments.stream().mapToLong(s -> quantities.getOrDefault(s.getId(), 0L)).sum();
    }

    /** Shared by {@link #search} and {@link #summaryStats} — see the class-level note on
     *  {@code ShipmentCriteria.deliveredDateFrom}/{@code deliveredDateTo} for why this can't
     *  live entirely inside {@link ShipmentSpecifications}. */
    private Specification<Shipment> buildSpecification(ShipmentCriteria criteria) {
        return buildSpecification(criteria, true);
    }

    private Specification<Shipment> buildSpecification(ShipmentCriteria criteria, boolean callerScoped) {
        ShipmentCriteria safe = criteria == null ? ShipmentCriteria.none() : criteria;
        var spec = ShipmentSpecifications.matching(safe);
        if (safe.parentCustomerId() != null) {
            spec = spec.and(ShipmentSpecifications.forBusinessCustomers(
                    customerService.groupIds(safe.parentCustomerId())));
        }
        if (safe.deliveredDateFrom() != null || safe.deliveredDateTo() != null) {
            Instant from = safe.deliveredDateFrom() != null
                    ? safe.deliveredDateFrom().atStartOfDay(ZoneOffset.UTC).toInstant() : Instant.EPOCH;
            Instant to = safe.deliveredDateTo() != null
                    ? safe.deliveredDateTo().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant() : Instant.now();
            List<UUID> deliveredIds = deliveryAssignmentRepository.findShipmentIdsDeliveredBetween(from, to);
            spec = spec.and((root, query, cb) -> deliveredIds.isEmpty()
                    ? cb.disjunction() : root.get("id").in(deliveredIds));
        }
        return callerScoped ? spec.and(ownBranchScope()) : spec;
    }

    /** A branch-bound caller (not a company/platform admin) only sees shipments their own
     *  branch booked, delivers, holds right now, or is next in line for. */
    private Specification<Shipment> ownBranchScope() {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return (root, query, cb) -> cb.conjunction();
        }
        UUID ownBranchId = userService.getCurrent().getBranchId();
        if (ownBranchId == null) {
            return (root, query, cb) -> cb.conjunction();
        }
        return (root, query, cb) -> cb.or(
                cb.equal(root.get("bookingBranchId"), ownBranchId),
                cb.equal(root.get("deliveryBranchId"), ownBranchId),
                cb.equal(root.get("currentLocationId"), ownBranchId),
                cb.equal(root.get("nextLocationId"), ownBranchId),
                cb.equal(root.get("bookedByBranchId"), ownBranchId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, BigDecimal> netAmountsFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, ShipmentCharge::getNetAmount));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, ShipmentCharge> chargesFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, c -> c));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, Instant> deliveredAtFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return deliveryAssignmentRepository.findByShipmentIdIn(shipmentIds).stream()
                .filter(a -> a.getDeliveredAt() != null)
                .collect(Collectors.toMap(DeliveryAssignment::getShipmentId, DeliveryAssignment::getDeliveredAt));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, Instant> receivedAtFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return historyRepository
                .findAllByCompanyIdAndShipmentIdInAndStatus(requireCompany(), shipmentIds, ShipmentStatus.IN_SCAN)
                .stream()
                .collect(Collectors.toMap(ShipmentStatusHistory::getShipmentId, ShipmentStatusHistory::getChangedAt,
                        (a, b) -> a.isAfter(b) ? a : b));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, String> invoiceNumbersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return ewayBillService.findLatestForShipments(shipmentIds).entrySet().stream()
                .filter(e -> e.getValue().invoiceNumber() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().invoiceNumber()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, String> ewayBillNumbersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return ewayBillService.findLatestForShipments(shipmentIds).entrySet().stream()
                .filter(e -> e.getValue().ewayBillNumber() != null)
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().ewayBillNumber()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, List<ShipmentAsset>> podAssetsFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return shipmentAssetRepository
                .findByShipmentIdInAndAssetTypeWithinCompany(shipmentIds, ShipmentAssetType.POD, requireCompany())
                .stream()
                .collect(Collectors.groupingBy(ShipmentAsset::getShipmentId));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, String> shipmentNumbersFor(Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) return Map.of();
        return shipmentRepository.findAllByCompanyIdAndIdIn(requireCompany(), shipmentIds).stream()
                .collect(Collectors.toMap(Shipment::getId, Shipment::getShipmentNumber));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> findByManifestIds(Collection<UUID> manifestIds) {
        if (manifestIds.isEmpty()) return List.of();
        return shipmentRepository.findAllByCompanyIdAndManifestIdIn(requireCompany(), manifestIds);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Map<UUID, List<Shipment>> findCarriedByManifestIds(Collection<UUID> manifestIds) {
        if (manifestIds.isEmpty()) return Map.of();
        UUID companyId = requireCompany();
        // Still on the manifest, plus those dispatched on it that have left it since (received at a hub).
        Map<UUID, Map<UUID, Shipment>> carried = new java.util.HashMap<>();
        for (Shipment s : shipmentRepository.findAllByCompanyIdAndManifestIdIn(companyId, manifestIds)) {
            carried.computeIfAbsent(s.getManifestId(), k -> new java.util.LinkedHashMap<>()).put(s.getId(), s);
        }
        List<Object[]> legs = historyRepository.findShipmentsInStatusOnManifests(
                companyId, manifestIds, ShipmentStatus.DISPATCHED);
        Set<UUID> leftIds = legs.stream()
                .filter(l -> !carried.getOrDefault((UUID) l[0], Map.of()).containsKey((UUID) l[1]))
                .map(l -> (UUID) l[1]).collect(Collectors.toSet());
        if (!leftIds.isEmpty()) {
            Map<UUID, Shipment> left = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, leftIds).stream()
                    .collect(Collectors.toMap(Shipment::getId, s -> s));
            for (Object[] leg : legs) {
                Shipment s = left.get((UUID) leg[1]);
                if (s != null) {
                    carried.computeIfAbsent((UUID) leg[0], k -> new java.util.LinkedHashMap<>())
                            .putIfAbsent(s.getId(), s);
                }
            }
        }
        return carried.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> List.copyOf(e.getValue().values())));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<String> partlyReceivedOn(UUID manifestId) {
        return shipmentRepository.findPartlyReceivedOnManifest(requireCompany(), manifestId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public boolean hasShipmentInTransitOn(UUID manifestId) {
        return shipmentRepository.existsByCompanyIdAndManifestIdAndStatus(
                requireCompany(), manifestId, ShipmentStatus.DISPATCHED);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentInvoice> getInvoices(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return invoiceRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public BigDecimal minimumChargeableWeight(Shipment shipment) {
        try {
            return minimumChargeableFor(shipment.getBusinessCustomerId());
        } catch (ResourceNotFoundException customerGone) {
            // A display hint only: a shipment must still open if its customer cannot be read.
            return companySettingsService.get().getDefaultChargeableWeightKg();
        }
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public BigDecimal cft(Shipment shipment) {
        try {
            com.courier.modules.customer.domain.Customer customer = businessCustomer(shipment.getBusinessCustomerId());
            return customer == null ? null : customer.effectiveCft();
        } catch (ResourceNotFoundException customerGone) {
            // A display hint only, as in minimumChargeableWeight.
            return com.courier.modules.customer.domain.Customer.DEFAULT_CFT;
        }
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentItem> getItems(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return itemRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public ShipmentCharges getCharges(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipmentId));

        List<com.courier.modules.pricing.application.calculator.ApplicableChargesCalculator.Line> applicableChargeLines =
                applicableChargesCalculator.resolve(shipment.getServiceTypeId(), shipment.getChargeableWeight(),
                        shipment.getActualWeight(), shipment.getNumberOfPackages(),
                        shipment.getBookingBranchId(), shipment.getDeliveryBranchId(), charge.getFreight());

        // Keeps its wire name, but also covers a per-box CP's own (no customer) booking. The charge
        // does not store its rate source, so this asks how the booking would be priced now.
        boolean perBoxPriced = shipment.getBusinessCustomerId() != null
                ? boxRates.perBoxCustomerName(companyId, shipment.getBusinessCustomerId()).isPresent()
                : branchService.isPerBoxBranch(shipment.getBookingBranchId());
        return new ShipmentCharges(charge, resolveRouteCode(charge), resolveRateCode(charge), applicableChargeLines,
                perBoxPriced);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentStatusHistory> getHistory(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentDocument> getDocuments(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return documentRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<ShipmentAsset> getAssets(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Optional<EwayBillService.EwayBillSnapshot> getEwayBill(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        return ewayBillService.findLatestForShipment(shipment.getId());
    }

    // ------------------------------------------------------------------- cancel

    @Override
    @Transactional
    @PreAuthorize(CAN_CANCEL)
    public Shipment cancel(UUID id, String remarks) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(id, companyId);

        if (!shipment.getStatus().isCancellable()) {
            throw new BusinessRuleException(
                    "Shipment %s is %s and can no longer be cancelled — it has left the branch."
                            .formatted(shipment.getShipmentNumber(), shipment.getStatus()));
        }
        if (remarks == null || remarks.isBlank()) {
            throw new BusinessRuleException("A reason is required to cancel a shipment.");
        }

        ShipmentStatus previous = shipment.getStatus();
        // A cancelled shipment leaves its manifest creation; the manifest module cancels the sheet too
        // when this was its last shipment (see ManifestCancellationListener).
        UUID manifestId = shipment.getManifestId();
        shipment.setManifestId(null);
        shipment.transitionTo(ShipmentStatus.CANCELLED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.CANCELLED, remarks.trim());
        releaseShipmentNumber(saved);

        log.info("Shipment {} ({}) cancelled in company {} by {}", saved.getShipmentNumber(),
                saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.SHIPMENT_CANCELLED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "previousStatus", previous.name()));
        ActivityContext.recordChange("Shipments", "Cancel",
                "Cancelled shipment %s: %s".formatted(saved.getShipmentNumber(), remarks.trim()),
                "Shipment", saved.getId().toString(),
                Map.of("status", previous.name()),
                Map.of("status", saved.getStatus().name(), "reason", remarks.trim()));
        eventPublisher.publishEvent(new ShipmentEvent.Cancelled(
                saved.getId(), companyId, saved.getShipmentNumber(), manifestId, Instant.now()));

        return saved;
    }

    // ---------------------------------------------------------------- documents

    @Override
    @Transactional
    @PreAuthorize(CAN_EDIT)
    public ShipmentDocument addDocument(UUID shipmentId, AddDocumentCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        ShipmentDocumentType type = parseDocumentType(command.documentType());

        ShipmentDocument document = ShipmentDocument.builder()
                .shipmentId(shipment.getId())
                .documentType(type)
                .documentName(command.documentName())
                .documentUrl(command.documentUrl())
                .remarks(command.remarks())
                .build();
        document.applyInvariants();
        ShipmentDocument saved = documentRepository.save(document);

        auditService.record(AuditAction.SHIPMENT_DOCUMENT_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "documentType", type.name()));
        Map<String, Object> doc = new java.util.LinkedHashMap<>();
        doc.put("documentType", type.name());
        doc.put("documentName", command.documentName());
        trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "SHIPMENT_DOCUMENT_ADDED",
                "Document added: " + shipment.getShipmentNumber(), null, doc);

        return saved;
    }

    private ShipmentDocumentType parseDocumentType(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessRuleException("A document type is required.");
        }
        try {
            return ShipmentDocumentType.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such document type: " + raw);
        }
    }

    // ============================================================= Shipment Movement (V19)

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public void requireFlowType(Collection<UUID> shipmentIds, FlowType flowType) {
        UUID companyId = requireCompany();
        for (UUID shipmentId : shipmentIds) {
            Shipment shipment = loadOrThrow(shipmentId, companyId);
            if (shipment.getFlowType() != flowType) {
                throw new BusinessRuleException(
                        "Shipment %s is a %s shipment — it cannot go on a %s manifest.".formatted(
                                shipment.getShipmentNumber(), shipment.getFlowType(), flowType));
            }
        }
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                                     UUID expectedDeliveryBranchId, String manifestDestinationCity) {
        return attachToManifest(shipmentId, manifestId, expectedBookingBranchId,
                expectedDeliveryBranchId, manifestDestinationCity, false);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public Shipment attachToManifest(UUID shipmentId, UUID manifestId, UUID expectedBookingBranchId,
                                     UUID expectedDeliveryBranchId, String manifestDestinationCity,
                                     boolean hubTransfer) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        if (shipment.getStatus() != ShipmentStatus.BOOKED && shipment.getStatus() != ShipmentStatus.READY_FOR_MANIFEST) {
            throw new BusinessRuleException("Shipment %s is %s — only BOOKED or READY_FOR_MANIFEST shipments can be "
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus())
                    + "added to a manifest.");
        }
        if (shipment.isAwaitingPickup()) {
            throw new BusinessRuleException("Shipment %s is still at the customer — receive it at the hub first."
                    .formatted(shipment.getShipmentNumber()));
        }
        // Compared against where the shipment actually is right now, not its fixed booking
        // branch — the same value for a single-leg shipment, but different once a crossing
        // shipment has advanced past its first hop (see ShipmentServiceImpl.scanOneIn).
        UUID actualPosition = shipment.getCurrentLocationId() != null
                ? shipment.getCurrentLocationId() : shipment.getBookingBranchId();

        if (shipment.getNextLocationId() == null && shipment.getDeliveryBranchId() == null) {
            // Manifest Creation's normal case since delivery-branch assignment moved here: nothing
            // has decided this shipment's next stop yet, so it can't be matched by branch —
            // matched by its own resolved destination city instead. Assigning the branch for
            // real, right here, is this shipment's very first delivery-branch assignment.
            if (!Objects.equals(actualPosition, expectedBookingBranchId)) {
                throw new BusinessRuleException(
                        "Shipment %s is not at this branch.".formatted(shipment.getShipmentNumber()));
            }
            // A hub Manifest Creation carries mixed destinations — the hub sorts them onward — and a
            // branch Manifest Creation with no destination city is a direct "send these to this branch"
            // pick, so the city match only applies when the sheet names a destination city.
            if (!hubTransfer && manifestDestinationCity != null && !manifestDestinationCity.isBlank()) {
                if (shipment.getToCity() == null
                        || !shipment.getToCity().trim().equalsIgnoreCase(manifestDestinationCity.trim())) {
                    throw new BusinessRuleException(
                            "Shipment %s is going to %s, not %s.".formatted(
                                    shipment.getShipmentNumber(), shipment.getToCity(), manifestDestinationCity));
                }
            }
            // A hub stop is only a next stop: the real delivery branch is assigned later, by
            // the hub's own Manifest Creation, once the shipment has been received there.
            if (!hubTransfer) {
                shipment.setDeliveryBranchId(expectedDeliveryBranchId);
            }
            shipment.setNextLocationId(expectedDeliveryBranchId);
            shipment.setRoutedByManifestId(manifestId);
        } else {
            // Already has a real next stop — a crossing hop still ahead, or a legacy row
            // booked before Manifest Creation deferred branch assignment. Same lane check as ever.
            UUID actualNextStop = shipment.getNextLocationId() != null
                    ? shipment.getNextLocationId() : shipment.getDeliveryBranchId();
            if (!Objects.equals(actualPosition, expectedBookingBranchId)
                    || !Objects.equals(actualNextStop, expectedDeliveryBranchId)) {
                throw new BusinessRuleException(
                        "Shipment %s travels a different lane than this manifest.".formatted(
                                shipment.getShipmentNumber()));
            }
        }

        ShipmentStatus previous = shipment.getStatus();
        shipment.setManifestId(manifestId);
        shipment.transitionTo(ShipmentStatus.MANIFEST_CREATED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.MANIFEST_CREATED,
                "Added to manifest", actualPosition, manifestId, null);
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public Shipment attachToPickupManifest(UUID shipmentId, UUID manifestId, UUID hubId, String manifestNumber) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        String number = shipment.getShipmentNumber();
        if (shipment.getStatus() != ShipmentStatus.BOOKED) {
            throw new BusinessRuleException("Shipment %s is %s — only a booked parcel can be picked up."
                    .formatted(number, shipment.getStatus()));
        }
        if (shipment.getManifestId() != null) {
            throw new BusinessRuleException("Shipment %s is already on a manifest.".formatted(number));
        }
        if (!shipment.isAwaitingPickup()) {
            throw new BusinessRuleException("Shipment %s is not waiting at the customer.".formatted(number));
        }
        if (!Objects.equals(shipment.originBranchId(), hubId)) {
            throw new BusinessRuleException("Shipment %s was booked at another hub.".formatted(number));
        }
        ShipmentStatus previous = shipment.getStatus();
        shipment.setManifestId(manifestId);
        shipment.setNextLocationId(hubId);
        shipment.setRoutedByManifestId(manifestId);
        shipment.transitionTo(ShipmentStatus.MANIFEST_CREATED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.MANIFEST_CREATED,
                "Picked up from customer — manifest " + manifestNumber, null, manifestId, null);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public String customerName(Shipment shipment) {
        if (shipment.getBusinessCustomerId() != null) {
            com.courier.modules.customer.domain.Customer customer =
                    customerService.getById(shipment.getBusinessCustomerId());
            String name = customer == null ? null : customer.displayName();
            if (name != null && !name.isBlank()) {
                return name.trim();
            }
        }
        return shipment.getSenderName() == null ? null : shipment.getSenderName().trim();
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public Shipment detachFromManifest(UUID shipmentId, UUID manifestId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        if (shipment.getStatus() != ShipmentStatus.MANIFEST_CREATED
                || !Objects.equals(shipment.getManifestId(), manifestId)) {
            throw new BusinessRuleException("Shipment %s is not on this manifest.".formatted(
                    shipment.getShipmentNumber()));
        }

        ShipmentStatus previous = shipment.getStatus();
        // A shipment still sitting at its own booking branch reverts to BOOKED, same as
        // ever. One that has already advanced past a crossing hop (its current location is
        // no longer where it was booked) reverts to READY_FOR_MANIFEST instead, so it stays
        // eligible for a future leg from wherever it physically is — not BOOKED, which would
        // let it be re-attached to a manifest starting from its original booking branch.
        // A Booked-at-Customer parcel its hub has received is past its pickup leg: READY_FOR_MANIFEST
        // too, never BOOKED.
        boolean atOriginalBookingBranch = shipment.getCurrentLocationId() == null
                || Objects.equals(shipment.getCurrentLocationId(), shipment.originBranchId());
        ShipmentStatus revertTo = atOriginalBookingBranch && !isReceivedFromPickup(shipment)
                ? ShipmentStatus.BOOKED : ShipmentStatus.READY_FOR_MANIFEST;
        shipment.setManifestId(null);
        // Only this manifest decided where the shipment goes, so off it, it is undecided again and can
        // be sent anywhere. A stop it already had is kept.
        if (manifestId.equals(shipment.getRoutedByManifestId())) {
            shipment.setNextLocationId(null);
            shipment.setDeliveryBranchId(null);
            shipment.setRoutedByManifestId(null);
        }
        shipment.transitionTo(revertTo);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, revertTo, "Removed from manifest");
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    public Shipment undoDispatch(UUID shipmentId, UUID manifestId, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getStatus() != ShipmentStatus.DISPATCHED
                || !Objects.equals(shipment.getManifestId(), manifestId)) {
            throw new BusinessRuleException("Shipment %s is not in transit on this manifest."
                    .formatted(shipment.getShipmentNumber()));
        }
        shipment.transitionTo(ShipmentStatus.MANIFEST_CREATED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, ShipmentStatus.DISPATCHED, ShipmentStatus.MANIFEST_CREATED,
                "Dispatch cancelled: " + reason, null, manifestId, null);
        return detachFromManifest(shipmentId, manifestId);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Shipment> findManifestCreatedShipments(UUID manifestId) {
        ShipmentCriteria criteria = new ShipmentCriteria(
                java.util.Set.of(ShipmentStatus.MANIFEST_CREATED), null, null, null, null, manifestId,
                null, null, null, null, null, null, null, null);
        return shipmentRepository.findAll(ShipmentSpecifications.matching(criteria));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<String> findEligibleDestinationCities(UUID currentLocationId) {
        UUID companyId = requireCompany();
        return shipmentRepository.findDistinctToCityByCompanyIdAndCurrentLocationIdAndStatusIn(
                companyId, currentLocationId,
                java.util.Set.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public long countArrivalsAt(UUID branchId, Instant from, Instant to) {
        UUID companyId = requireCompany();
        return historyRepository.countByCompanyIdAndBranchIdAndStatusInAndChangedAtBetween(
                companyId, branchId, java.util.Set.of(ShipmentStatus.IN_SCAN, ShipmentStatus.READY_FOR_MANIFEST),
                from, to);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public List<Shipment> transitionToDispatched(List<UUID> shipmentIds, UUID manifestId, UUID vehicleId,
                                                 UUID bookingBranchId) {
        UUID companyId = requireCompany();
        List<Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds);
        List<Shipment> saved = new ArrayList<>(shipments.size());
        for (Shipment shipment : shipments) {
            ShipmentStatus previous = shipment.getStatus();
            shipment.transitionTo(ShipmentStatus.DISPATCHED);
            Shipment s = shipmentRepository.save(shipment);
            appendHistory(s, companyId, previous, ShipmentStatus.DISPATCHED, "Manifest dispatched",
                    bookingBranchId, manifestId, vehicleId);
            saved.add(s);
            eventPublisher.publishEvent(new ShipmentEvent.Dispatched(s.getId(), companyId, Instant.now()));
        }
        auditService.record(AuditAction.MANIFEST_DISPATCHED, "Manifest", manifestId,
                Map.of("shipmentCount", saved.size(), "vehicleId", String.valueOf(vehicleId)));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_CREATE') or hasAuthority('MANIFEST_DISPATCH')")
    public List<Shipment> markPickedUpForDirectDelivery(List<UUID> shipmentIds) {
        UUID companyId = requireCompany();
        List<Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds);
        List<Shipment> saved = new ArrayList<>(shipments.size());
        for (Shipment shipment : shipments) {
            ShipmentStatus previous = shipment.getStatus();
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment s = shipmentRepository.save(shipment);
            appendHistory(s, companyId, previous, ShipmentStatus.IN_SCAN,
                    "Picked up by company vehicle for direct delivery — no delivery branch",
                    null, s.getManifestId(), null);
            saved.add(s);
        }
        return saved;
    }

    // Branch commission is credited here, when the shipment is in-scanned at its own final
    // delivery branch — not at Trip Challan (manifest dispatch) creation, per direct user
    // request. Same condition booking used to gate the credit on: the payment mode collects
    // at booking, and the booking branch itself has instantCommission on. Caller already
    // checked paymentMode.isCollectAtBooking().
    private void publishInScanCommissionIfEarned(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        if (shipment.getBookingCommissionCreditedAt() != null || isTbbNow(shipment)) {
            return;
        }
        BigDecimal branchCommission = eligibleBranchCommission(shipment.getBookingBranchId(), charge);
        if (branchCommission.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        stampBookingCommission(shipment, branchCommission);
        eventPublisher.publishEvent(new ShipmentEvent.InScanCommissionEarned(
                shipment.getId(), companyId, shipment.getBookingBranchId(), shipment.getShipmentNumber(),
                branchCommission, Instant.now()));
    }

    // Owner rule (2027-01-01): a TBB (credit) shipment earns no commission of any kind — not the
    // booking branch's, not the delivery branch's DRS / weight / ODA credits. Read at the moment
    // the commission would be credited, so a later payment-mode change is followed. Going forward
    // only: what an old TBB shipment was already credited stays.
    private boolean isTbbNow(Shipment shipment) {
        return isTbb(paymentModeService.getById(shipment.getPaymentModeId()));
    }

    // For commission reports: a shipment whose booking commission the branch does (or did) get —
    // any non-TBB shipment, and a TBB one only if it was credited before the rule (history).
    private static java.util.function.Predicate<Shipment> earnsBranchCommission(Map<UUID, PaymentMode> modes) {
        return s -> !PaymentMode.isTbb(modes.get(s.getPaymentModeId())) || s.getBookingCommissionCreditedAt() != null;
    }

    // Company setting: HUB_IN_SCAN | DELIVERY_BRANCH_IN_SCAN | DELIVERED. TO_PAY/COD ignore it
    // and always wait for delivery, when the consignee's payment is actually collected.
    private String commissionCreditTrigger() {
        String trigger = companySettingsService.get().getCommissionCreditTrigger();
        return trigger == null ? "HUB_IN_SCAN" : trigger;
    }

    // Marks the booking commission as credited before the AFTER_COMMIT listener posts it, so a
    // second scan can never publish it again; the listener clears the stamp if the wallet
    // credit fails, which puts the shipment back in the report's PENDING list.
    private void stampBookingCommission(Shipment shipment, BigDecimal amount) {
        shipment.setBookingCommissionCreditedAt(Instant.now());
        shipment.setBookingCommissionCreditedAmount(amount);
        shipmentRepository.save(shipment);
    }

    // Delivery-side mirror of publishInScanCommissionIfEarned, for collect-at-delivery
    // (TO_PAY/COD) shipments only — their booking branch never gets an InScanCommissionEarned
    // (gated to collect-at-booking payment modes), so without this the booking branch's
    // commission on a TO_PAY order was never credited at all. Caller already checked
    // paymentMode.isCollectAtDelivery().
    private void publishDeliveryCommissionIfEarned(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        if (shipment.getBookingCommissionCreditedAt() != null || isTbbNow(shipment)) {
            return;
        }
        BigDecimal branchCommission = eligibleBranchCommission(shipment.getBookingBranchId(), charge);
        if (branchCommission.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        stampBookingCommission(shipment, branchCommission);
        eventPublisher.publishEvent(new ShipmentEvent.DeliveryCommissionEarned(
                shipment.getId(), companyId, shipment.getBookingBranchId(), shipment.getShipmentNumber(),
                branchCommission, Instant.now()));
    }

    // Zero when the booking branch has instantCommission off — same as if there were
    // nothing to credit, so callers don't need a separate check. instantCommissionOf(), not
    // getById(): the caller in-scanning here is routinely a different branch than the one
    // that booked the shipment, and getById()'s own-branch-only visibility check 404s on
    // exactly that — a real, active branch the caller just isn't allowed to *view* directly.
    private BigDecimal eligibleBranchCommission(UUID bookingBranchId, ShipmentCharge charge) {
        if (!branchService.instantCommissionOf(bookingBranchId)) {
            return BigDecimal.ZERO;
        }
        // Only the branch's own two lines — the same as totalCommission since V136; the
        // company's own commissionOnBasicFreight is company revenue and must never land in
        // the branch's wallet.
        return charge.getCommissionOnBasicFreight().add(charge.getBranchCommissionOnOtherAmount());
    }

    @Override
    @Transactional
    // Role tier OR the menu-granted In Scan permission (MANIFEST_RECEIVE) — role-only ignored overrides.
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_RECEIVE') or hasAuthority('HUB_IN_SCAN')")
    public BulkMovementResult inScan(UUID receivingBranchId, List<String> trackingNumbers, String manifestNumber,
                                      List<String> missingTrackingNumbers, String remarks, String photoUrl) {
        UUID companyId = requireCompany();
        List<MovementOutcome> outcomes = new ArrayList<>();
        for (String trackingNumber : trackingNumbers) {
            outcomes.add(scanOneInWithoutTally(companyId, receivingBranchId, trackingNumber, remarks, photoUrl));
        }
        List<ShipmentEvent.ShortEntry> shorts = (missingTrackingNumbers == null ? List.<String>of() : missingTrackingNumbers)
                .stream().map(t -> new ShipmentEvent.ShortEntry(t, null, null)).toList();
        return new BulkMovementResult(outcomes, null, reportShortage(companyId, receivingBranchId, manifestNumber, shorts));
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_RECEIVE') or hasAuthority('HUB_IN_SCAN')")
    public BulkMovementResult inScan(UUID receivingBranchId, List<String> trackingNumbers, String manifestNumber,
                                      List<String> missingTrackingNumbers, String remarks, String photoUrl,
                                      List<String> scannedPackages) {
        if (scannedPackages == null) {
            return inScan(receivingBranchId, trackingNumbers, manifestNumber, missingTrackingNumbers, remarks, photoUrl);
        }
        UUID companyId = requireCompany();
        PackageScanTally tally = PackageScanTally.of(scannedPackages);
        List<MovementOutcome> outcomes = new ArrayList<>();
        List<ShipmentEvent.ShortEntry> missing = new ArrayList<>();
        (missingTrackingNumbers == null ? List.<String>of() : missingTrackingNumbers)
                .forEach(t -> missing.add(new ShipmentEvent.ShortEntry(t, null, null)));
        for (String trackingNumber : trackingNumbers) {
            Optional<Shipment> found = shipmentRepository.findByCompanyIdAndTrackingNumber(companyId, trackingNumber);
            if (found.isEmpty()) {
                // Not an exact AWB (a label id or shipment number): no package tally applies.
                outcomes.add(scanOneInWithoutTally(companyId, receivingBranchId, trackingNumber, remarks, photoUrl));
                continue;
            }
            int packages = found.get().getNumberOfPackages() == null ? 1 : found.get().getNumberOfPackages();
            if (!tally.isComplete(trackingNumber, packages)) {
                // Allow and report: a shipment short of packages is not received; it stays
                // DISPATCHED on the manifest and goes on the shortage ticket with its count.
                missing.add(new ShipmentEvent.ShortEntry(trackingNumber, tally.scannedCount(trackingNumber, packages), packages));
                continue;
            }
            String text = (remarks == null || remarks.isBlank() ? "In scan" : remarks)
                    + " — all %d package(s) scanned".formatted(packages);
            outcomes.add(scanOneIn(companyId, receivingBranchId, trackingNumber, text, photoUrl));
        }
        return new BulkMovementResult(outcomes, null, reportShortage(companyId, receivingBranchId, manifestNumber, missing));
    }

    /** Raises the shortage ticket and announces the short shipments (the Short Shipment Report records
     *  them from {@link ShipmentEvent.ShortageReported}). Returns the ticket number, null when none. */
    private String reportShortage(UUID companyId, UUID receivingBranchId, String manifestNumber,
                                  List<ShipmentEvent.ShortEntry> shorts) {
        if (shorts.isEmpty()) {
            return null;
        }
        // The ticket is read by people, who know a shipment by its shipment number; the entries keep the AWB.
        Map<String, String> numbers = new HashMap<>();
        shipmentRepository.findAllByCompanyIdAndTrackingNumberIn(companyId,
                        shorts.stream().map(ShipmentEvent.ShortEntry::trackingNumber).toList())
                .forEach(s -> numbers.put(s.getTrackingNumber(), s.getShipmentNumber()));
        List<String> lines = shorts.stream()
                .map(e -> {
                    String number = numbers.getOrDefault(e.trackingNumber(), e.trackingNumber());
                    return e.packagesTotal() == null ? number
                            : "%s (%d of %d packages scanned)".formatted(number, e.packagesScanned(), e.packagesTotal());
                })
                .toList();
        String ticketNumber = raiseShortageTicket(receivingBranchId, manifestNumber, lines);
        eventPublisher.publishEvent(new ShipmentEvent.ShortageReported(companyId, receivingBranchId, manifestNumber,
                ticketNumber, List.copyOf(shorts), Instant.now()));
        return ticketNumber;
    }

    /**
     * The operator's own explicit "not physically on this THC" checklist answer — see
     * {@link ShipmentService#inScan}'s own doc. Never blocks or rolls back the in-scan
     * itself: a missing "Shipment Issue" category (SUPER_ADMIN deactivated/renamed it) just
     * skips the ticket with a warning, same graceful-degradation precedent every other
     * best-effort side effect in this module follows.
     */
    private String raiseShortageTicket(UUID receivingBranchId, String manifestNumber,
                                        List<String> missingTrackingNumbers) {
        Optional<TicketCategory> category = ticketCategoryService.listCategories().stream()
                .filter(TicketCategory::isActive)
                .filter(c -> "Shipment Issue".equalsIgnoreCase(c.getName()))
                .findFirst();
        if (category.isEmpty()) {
            log.warn("No 'Shipment Issue' ticket category found — skipping auto-raised shortage ticket "
                    + "for {} short-received shipment(s) at branch {}", missingTrackingNumbers.size(), receivingBranchId);
            return null;
        }
        String manifestRef = (manifestNumber == null || manifestNumber.isBlank()) ? "" : " (" + manifestNumber + ")";
        String subject = "Short shipment received — %d shipment(s)%s".formatted(missingTrackingNumbers.size(), manifestRef);
        String description = ("The following %d shipment(s) were left unchecked as \"not physically available\" "
                + "during In Scan%s and are still showing DISPATCHED: %s.")
                .formatted(missingTrackingNumbers.size(), manifestRef, String.join(", ", missingTrackingNumbers));
        Ticket ticket = ticketService.create(new CreateTicketCommand(
                subject, description, category.get().getId(), null, TicketPriority.HIGH,
                null, null, receivingBranchId, null));
        log.info("Auto-raised ticket {} ({}) for {} short-received shipment(s) at branch {}",
                ticket.getTicketNumber(), ticket.getId(), missingTrackingNumbers.size(), receivingBranchId);
        return ticket.getTicketNumber();
    }

    /**
     * A scanned or typed value: AWB, shipment number, or a label's package id — labels carry
     * {@code <shipment number>-001}, those printed before 2027 {@code <AWB>-001}. A package id
     * counts only when its number is within the shipment's {@code numberOfPackages}, and a whole
     * shipment number that happens to end in {@code -NNN} wins over reading it as a label. Used by
     * tracking lookup, In Scan and hub out-scan, so all three accept the same values.
     */
    private Optional<Shipment> findByTrackingOrPackageId(UUID companyId, String scanned) {
        if (scanned == null || scanned.isBlank()) return Optional.empty();
        String value = scanned.trim();
        Optional<Shipment> exact = shipmentRepository.findByCompanyIdAndTrackingNumber(companyId, value);
        if (exact.isPresent()) return exact;
        Optional<PackageId> label = PackageId.parse(value);
        Optional<Shipment> byPackage = label
                .flatMap(p -> shipmentRepository.findByCompanyIdAndTrackingNumber(companyId, p.number())
                        .filter(s -> hasPackage(s, p.packageNo())));
        if (byPackage.isPresent()) return byPackage;
        Optional<Shipment> byNumber = shipmentRepository.findByCompanyIdAndShipmentNumber(companyId, value);
        if (byNumber.isPresent()) return byNumber;
        return label.flatMap(p -> shipmentRepository.findByCompanyIdAndShipmentNumber(companyId, p.number())
                .filter(s -> hasPackage(s, p.packageNo())));
    }

    private static boolean hasPackage(Shipment s, int packageNo) {
        return packageNo <= (s.getNumberOfPackages() == null ? 1 : s.getNumberOfPackages());
    }

    /**
     * The hub receives its own Booked-at-Customer parcel off a "Pickup to my hub" manifest. It is
     * now at the hub like any hub-booked parcel: READY_FOR_MANIFEST, off the pickup manifest, no
     * stop decided. Unlike a crossing-hub receive, no crossing hop is completed and no booking
     * commission is earned — the hub is where it was booked, same as a parcel booked at the counter.
     * InScanned still fires so the pickup manifest completes once nothing on it is DISPATCHED.
     */
    private MovementOutcome receivePickup(Shipment shipment, UUID companyId, UUID hubId, String reference,
                                          String photoUrl) {
        ShipmentStatus previous = shipment.getStatus();
        UUID arrivedOn = shipment.getManifestId();
        shipment.markPickupReceived(Instant.now());
        shipment.setCurrentLocationId(hubId);
        shipment.setManifestId(null);
        if (Objects.equals(arrivedOn, shipment.getRoutedByManifestId())) {
            shipment.setNextLocationId(null);
            shipment.setRoutedByManifestId(null);
        }
        shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.READY_FOR_MANIFEST,
                "Received at " + branchService.getById(hubId).getBranchName(), hubId, arrivedOn, null);
        recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
        auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "pickupReceived", true));
        eventPublisher.publishEvent(new ShipmentEvent.InScanned(saved.getId(), companyId, hubId, arrivedOn, Instant.now()));
        // Booked on behalf of a branch: its parcel has now reached a hub, so the branch earns as it
        // would on that hub's in-scan.
        if (saved.getBookedByBranchId() != null) {
            creditHubArrivalCommission(saved, companyId);
        }
        return new MovementOutcome(reference, true, null);
    }

    /** An in-scan with no package tally behind it (a tick box, or a bare tracking number): a parcel
     *  still at the customer is refused — pickup parcels are received only by scanning every label.
     *  One on no manifest yet gets scanOneIn's usual status refusal instead. */
    private MovementOutcome scanOneInWithoutTally(UUID companyId, UUID receivingBranchId, String trackingNumber,
                                                  String remarks, String photoUrl) {
        Optional<Shipment> found = findByTrackingOrPackageId(companyId, trackingNumber);
        if (found.isPresent() && found.get().isAwaitingPickup()
                && found.get().getStatus() == ShipmentStatus.DISPATCHED) {
            return new MovementOutcome(trackingNumber, false,
                    "Scan every package label of %s — pickup parcels cannot be ticked."
                            .formatted(found.get().getTrackingNumber()));
        }
        return scanOneIn(companyId, receivingBranchId, trackingNumber, remarks, photoUrl);
    }

    private MovementOutcome scanOneIn(UUID companyId, UUID receivingBranchId, String trackingNumber,
                                       String remarks, String photoUrl) {
        Optional<Shipment> found = findByTrackingOrPackageId(companyId, trackingNumber);
        if (found.isEmpty()) {
            return new MovementOutcome(trackingNumber, false, "No such shipment number.");
        }
        Shipment shipment = found.get();
        if (shipment.getStatus() != ShipmentStatus.DISPATCHED) {
            return new MovementOutcome(trackingNumber, false,
                    "Cannot be received — currently " + shipment.getStatus() + ".");
        }
        // A shipment's next stop is its crossing hop when it has one still ahead, otherwise
        // its own delivery branch — the same value for a non-crossing shipment either way
        // (pre-V37 rows fall back to deliveryBranchId, since they never got nextLocationId
        // written).
        UUID expectedNextStop = shipment.getNextLocationId() != null
                ? shipment.getNextLocationId() : shipment.getDeliveryBranchId();
        if (!Objects.equals(expectedNextStop, receivingBranchId)) {
            return new MovementOutcome(trackingNumber, false,
                    "Receiving branch does not match this shipment's next stop.");
        }
        if (shipment.isAwaitingPickup()) {
            return receivePickup(shipment, companyId, receivingBranchId, trackingNumber, photoUrl);
        }

        boolean finalDestination = Objects.equals(shipment.getDeliveryBranchId(), receivingBranchId);
        ShipmentStatus previous = shipment.getStatus();
        UUID arrivedOn = shipment.getManifestId();
        shipment.setCurrentLocationId(receivingBranchId);

        if (finalDestination) {
            shipment.transitionTo(ShipmentStatus.IN_SCAN);
            Shipment saved = shipmentRepository.save(shipment);
            appendHistory(saved, companyId, previous, ShipmentStatus.IN_SCAN,
                    remarks == null || remarks.isBlank() ? "In scan" : remarks.trim(),
                    receivingBranchId, saved.getManifestId(), null);
            recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
            auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                    Map.of("shipmentNumber", saved.getShipmentNumber()));
            eventPublisher.publishEvent(new ShipmentEvent.ReceivedAtBranch(saved.getId(), companyId, Instant.now()));
            eventPublisher.publishEvent(new ShipmentEvent.InScanned(saved.getId(), companyId, receivingBranchId, arrivedOn, Instant.now()));

            // TO_PAY's freight is the branch's liability the instant the shipment is
            // physically here, not deferred to actual delivery like COD (the consignee's
            // amount, only real once collected) — see ShipmentEvent.ToPayReceivedAtDeliveryBranch.
            // Collect-at-booking's booking-branch commission also credits here now, on
            // arrival at the final delivery branch, not on Trip Challan creation — see
            // ShipmentEvent.InScanCommissionEarned.
            PaymentMode paymentMode = paymentModeService.getById(saved.getPaymentModeId());
            boolean toPay = paymentMode.isCollectAtDelivery() && !paymentMode.isCashOnDelivery();
            boolean creditAtScan = "HUB_IN_SCAN".equals(commissionCreditTrigger());
            if (paymentMode.isCollectAtBooking() || toPay || creditAtScan) {
                ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
                if (toPay) {
                    eventPublisher.publishEvent(new ShipmentEvent.ToPayReceivedAtDeliveryBranch(
                            saved.getId(), companyId, receivingBranchId, saved.getShipmentNumber(),
                            charge.getNetAmount(), Instant.now()));
                }
                if (!"DELIVERED".equals(commissionCreditTrigger())
                        && (!toPay || creditAtScan) && (paymentMode.isCollectAtBooking() || creditAtScan)) {
                    publishInScanCommissionIfEarned(saved, companyId, charge);
                }
            }
            return new MovementOutcome(trackingNumber, true, null);
        }

        // Received at an intermediate crossing hub, not the final branch: this hop of the
        // route is done, and the shipment is ready for its next leg's manifest — not
        // IN_SCAN, which this codebase's out-for-delivery worklist would otherwise treat as
        // "arrived, ready to go out for delivery" at the wrong branch.
        UUID nextHop = crossingService.arriveAt(shipment.getId(), receivingBranchId)
                .orElse(shipment.getDeliveryBranchId());
        shipment.setNextLocationId(nextHop);
        shipment.setManifestId(null);
        shipment.transitionTo(ShipmentStatus.READY_FOR_MANIFEST);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.READY_FOR_MANIFEST,
                remarks == null || remarks.isBlank() ? "In scan at crossing hub, ready for next leg" : remarks.trim(),
                receivingBranchId, null, null);
        recordAsset(saved.getId(), companyId, ShipmentAssetType.IN_SCAN, "PHOTO", photoUrl);
        auditService.record(AuditAction.SHIPMENT_IN_SCANNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "crossingHub", true));
        eventPublisher.publishEvent(new ShipmentEvent.InScanned(saved.getId(), companyId, receivingBranchId, arrivedOn, Instant.now()));

        // Booking-branch commission credits on the first in-scan at a hub, not only at the
        // final delivery branch — every payment mode, including TO_PAY/COD (company setting
        // HUB_IN_SCAN).
        if ("HUB_IN_SCAN".equals(commissionCreditTrigger())
                && branchService.isHubBranch(receivingBranchId)) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
            publishInScanCommissionIfEarned(saved, companyId, charge);
        }
        return new MovementOutcome(trackingNumber, true, null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public BulkMovementResult assignOutForDelivery(Collection<UUID> shipmentIds, UUID deliveryUserId,
                                                    String personName, String personMobile,
                                                    UUID vehicleId, BigDecimal fuelCost, BigDecimal deliveryCharge) {
        UUID companyId = requireCompany();
        String name = personName == null ? null : personName.trim();
        String mobile = personMobile == null ? null : personMobile.trim();
        if (deliveryUserId != null) {
            userService.getById(deliveryUserId); // 404s if foreign/missing — no role restriction, see module doc
        } else if (name == null || name.isEmpty()) {
            throw new BusinessRuleException("Delivery person name is required.");
        }

        String drsNumber = nextDrsNumber(companyId);
        UUID ownBranchId = callerOwnBranchId();
        List<MovementOutcome> outcomes = new ArrayList<>();
        for (UUID shipmentId : shipmentIds) {
            outcomes.add(assignOneOutForDelivery(companyId, shipmentId, deliveryUserId, name, mobile, drsNumber,
                    vehicleId, fuelCost, deliveryCharge, ownBranchId));
        }
        return new BulkMovementResult(outcomes, drsNumber);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public void requireVendor(UUID vendorId) {
        vendor(vendorId);
    }

    private com.courier.modules.company.domain.Branch vendor(UUID vendorId) {
        com.courier.modules.company.domain.Branch vendor = branchService.getById(vendorId);
        if (vendor.getBranchType() != com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER) {
            throw new BusinessRuleException("%s is not a vendor.".formatted(vendor.getBranchName()));
        }
        return vendor;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public void setDrsVendor(String drsNumber, UUID vendorId) {
        if (vendorId == null || drsNumber == null) {
            return;
        }
        UUID companyId = requireCompany();
        com.courier.modules.company.domain.Branch vendor = vendor(vendorId);
        List<DeliveryAssignment> rows = deliveryAssignmentRepository.findByCompanyAndDrsNumber(companyId, drsNumber);
        rows.forEach(r -> r.setVendorId(vendorId));
        deliveryAssignmentRepository.saveAll(rows);
        trailDrs(drsNumber, "DRS_VENDOR_SET", "DRS " + drsNumber + " handed to vendor " + vendor.getBranchName(),
                null, Map.of("vendorId", vendorId.toString(), "vendor", vendor.getBranchName()));
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public void setDrsHireCharge(String drsNumber, BigDecimal hireCharge) {
        if (hireCharge == null || drsNumber == null) {
            return;
        }
        List<DeliveryAssignment> rows = deliveryAssignmentRepository.findByCompanyAndDrsNumber(requireCompany(), drsNumber);
        if (rows.isEmpty()) {
            return;
        }
        rows.forEach(r -> r.setHireCharge(hireCharge));
        deliveryAssignmentRepository.saveAll(rows);
        trailDrs(drsNumber, "DRS_HIRE_CHARGE_SET", "DRS " + drsNumber + " vehicle hire charge " + hireCharge.toPlainString(),
                null, Map.of("hireCharge", hireCharge));
    }

    /** One driver's day can span several DRSs: each DRS's charge counts once, however many rows carry it. */
    private static BigDecimal totalHireCharge(List<DeliveryAssignment> assignments) {
        Map<String, BigDecimal> perDrs = new java.util.HashMap<>();
        assignments.stream().filter(a -> a.getHireCharge() != null && a.getDrsNumber() != null)
                .forEach(a -> perDrs.put(a.getDrsNumber(), a.getHireCharge()));
        return perDrs.values().stream().reduce(BigDecimal::add).orElse(null);
    }

    /** The branch (or hub) a branch-bound caller works at; null for a company/platform admin
     *  or a user with no branch, who may act for any branch — same rule as {@link #ownBranchScope}. */
    private UUID callerOwnBranchId() {
        com.courier.shared.security.AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return null;
        }
        return userService.getCurrent().getBranchId();
    }

    /**
     * Received at a hub with no delivery branch assigned: either away from its booking branch, or a
     * Booked-at-Customer parcel its own booking hub has received from pickup.
     */
    private static boolean isHubDirect(Shipment shipment) {
        return shipment.getDeliveryBranchId() == null
                && shipment.getCurrentLocationId() != null
                && (!Objects.equals(shipment.getCurrentLocationId(), shipment.originBranchId())
                        || isReceivedFromPickup(shipment));
    }

    /**
     * Booked at this hub's own counter and still there, with no delivery branch: the hub may deliver
     * it itself. BOOKED before its first DRS, READY_FOR_MANIFEST after a failed attempt. A parcel
     * still at the customer, on a manifest, or booked at a branch that is not a hub does not count.
     */
    private boolean isWaitingAtBookingHub(Shipment shipment) {
        return (shipment.getStatus() == ShipmentStatus.BOOKED
                        || shipment.getStatus() == ShipmentStatus.READY_FOR_MANIFEST)
                && isAtBookingCounter(shipment)
                && shipment.getManifestId() == null
                && isHubBranch(shipment.originBranchId());
    }

    private static boolean isAtBookingCounter(Shipment shipment) {
        return shipment.getDeliveryBranchId() == null
                && shipment.getBookedAt() != BookedAt.CUSTOMER
                && (shipment.getCurrentLocationId() == null
                        || Objects.equals(shipment.getCurrentLocationId(), shipment.originBranchId()));
    }

    private boolean isHubBranch(UUID branchId) {
        com.courier.modules.company.domain.Branch branch = branchId == null ? null : branchService.getById(branchId);
        return branch != null && branch.getBranchType() == com.courier.modules.company.domain.BranchType.HUB;
    }

    /** Whether the DRS the shipment is out on took it straight from its booking hub's counter, and
     *  not from IN_SCAN as a Direct Company Delivery. */
    private boolean wentOutFromBookingHub(Shipment shipment) {
        return isAtBookingCounter(shipment)
                && historyRepository.findAllByShipmentIdWithinCompany(shipment.getId(), shipment.getCompanyId())
                        .stream()
                        .filter(h -> h.getStatus() == ShipmentStatus.OUT_FOR_DELIVERY)
                        .reduce((first, second) -> second)
                        .filter(h -> h.getPreviousStatus() != ShipmentStatus.IN_SCAN)
                        .isPresent();
    }

    private static boolean isReceivedFromPickup(Shipment shipment) {
        return shipment.getBookedAt() == BookedAt.CUSTOMER && shipment.getPickupReceivedAt() != null;
    }

    private MovementOutcome assignOneOutForDelivery(UUID companyId, UUID shipmentId, UUID deliveryUserId,
                                                      String personName, String personMobile, String drsNumber, UUID vehicleId, BigDecimal fuelCost,
                                                      BigDecimal deliveryCharge, UUID ownBranchId) {
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId).orElse(null);
        if (shipment == null) {
            return new MovementOutcome(shipmentId.toString(), false, "No such shipment.");
        }
        // A shipment received at a hub (READY_FOR_MANIFEST, no delivery branch assigned) may be
        // delivered straight from the hub, and so may one booked at the hub's own counter.
        boolean atHubUnassigned = (shipment.getStatus() == ShipmentStatus.READY_FOR_MANIFEST
                && isHubDirect(shipment)) || isWaitingAtBookingHub(shipment);
        if (atHubUnassigned && shipment.getCurrentLocationId() == null) {
            shipment.setCurrentLocationId(shipment.originBranchId());
        }
        if (shipment.getStatus() != ShipmentStatus.IN_SCAN && !atHubUnassigned) {
            return new MovementOutcome(shipment.getShipmentNumber(), false,
                    "Cannot be assigned — currently " + shipment.getStatus() + ".");
        }
        // A branch or hub login puts only its own shipments on its DRS — the ones Generate DRS
        // lists for it: delivered by its branch, or received at its hub with no delivery branch.
        // A Direct shipment (IN_SCAN, no delivery branch) is company-wide, as the page shows it.
        if (ownBranchId != null) {
            UUID heldBy = atHubUnassigned ? shipment.getCurrentLocationId() : shipment.getDeliveryBranchId();
            if (heldBy != null && !heldBy.equals(ownBranchId)) {
                return new MovementOutcome(shipment.getShipmentNumber(), false,
                        "Cannot be assigned — not at your branch.");
            }
        }

        // The branch this run belongs to (DRS Report). A hub's own delivery has no delivery branch on the
        // shipment, so it is the branch making the DRS, else where the parcel is.
        UUID drsBranchId = shipment.getDeliveryBranchId() != null ? shipment.getDeliveryBranchId()
                : ownBranchId != null ? ownBranchId : shipment.getCurrentLocationId();
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseGet(() -> {
                    DeliveryAssignment fresh = DeliveryAssignment.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setShipmentId(shipmentId);
                    return fresh;
                });
        if (assignment.isNew()) {
            assignment.setDeliveryBranchId(drsBranchId);
            assignment.setDeliveryUserId(deliveryUserId);
            assignment.setDeliveryPersonName(personName);
            assignment.setDeliveryPersonMobile(personMobile);
            assignment.setAssignedAt(Instant.now());
        } else {
            assignment.reassign(deliveryUserId, personName, personMobile, drsBranchId);
        }
        assignment.setDrsNumber(drsNumber);
        assignment.setVehicleId(vehicleId);
        assignment.setFuelCost(fuelCost);
        assignment.setDeliveryCharge(deliveryCharge);
        deliveryAssignmentRepository.save(assignment);

        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.OUT_FOR_DELIVERY);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.OUT_FOR_DELIVERY, "DRS",
                shipment.getDeliveryBranchId(), saved.getManifestId(), null);
        trailDrs(drsNumber, "DRS_SHIPMENT_ADDED",
                "DRS " + drsNumber + ": shipment " + saved.getShipmentNumber() + " assigned to " + personName,
                null, Map.of("drsNumber", drsNumber, "shipmentNumber", saved.getShipmentNumber(),
                        "deliveryPerson", String.valueOf(personName), "deliveryUserId", String.valueOf(deliveryUserId)));
        auditService.record(AuditAction.SHIPMENT_OUT_FOR_DELIVERY_ASSIGNED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "deliveryUserId", String.valueOf(deliveryUserId),
                        "deliveryPerson", String.valueOf(personName)));
        eventPublisher.publishEvent(new ShipmentEvent.OutForDelivery(saved.getId(), companyId, Instant.now()));
        return new MovementOutcome(saved.getShipmentNumber(), true, null);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public DeliveryOtpIssued requestDeliveryDispatchOtp(UUID deliveryUserId) {
        UUID companyId = requireCompany();
        // Same "any real user of this company" check assignOutForDelivery itself uses.
        com.courier.modules.company.domain.User deliveryUser = userService.getById(deliveryUserId);
        String mobile = deliveryUser.getMobile();
        if (mobile == null || mobile.isBlank()) {
            throw new BusinessRuleException(
                    "%s has no mobile number on file — add one before requesting an OTP."
                            .formatted(deliveryUser.effectiveDisplayName()));
        }

        DeliveryDispatchOtp challenge = deliveryDispatchOtpRepository
                .findByCompanyIdAndDeliveryUserId(companyId, deliveryUserId)
                .orElseGet(() -> {
                    DeliveryDispatchOtp fresh = DeliveryDispatchOtp.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setDeliveryUserId(deliveryUserId);
                    return fresh;
                });

        int expiryMinutes = Optional.ofNullable(companySettingsService.get().getOtpExpiryMinutes())
                .orElse(DEFAULT_OTP_EXPIRY_MINUTES);
        String otp = generateOtp();
        challenge.issue(passwordEncoder.encode(otp), Instant.now().plus(expiryMinutes, ChronoUnit.MINUTES));
        deliveryDispatchOtpRepository.save(challenge);

        sendOtpSms(companyId, mobile, otp, expiryMinutes);

        log.info("Delivery OTP issued for delivery user {} in company {} by {}",
                deliveryUserId, companyId, currentActor());

        return new DeliveryOtpIssued(maskMobile(mobile), expiryMinutes);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_ASSIGN')")
    public void verifyDeliveryDispatchOtp(UUID deliveryUserId, String otp) {
        UUID companyId = requireCompany();
        DeliveryDispatchOtp challenge = deliveryDispatchOtpRepository
                .findByCompanyIdAndDeliveryUserId(companyId, deliveryUserId)
                .orElseThrow(() -> new BusinessRuleException("Request a delivery OTP before verifying it."));
        boolean codeMatched = challenge.getOtpHash() != null
                && otp != null && passwordEncoder.matches(otp.trim(), challenge.getOtpHash());
        challenge.registerVerificationAttempt(codeMatched);
        deliveryDispatchOtpRepository.save(challenge);

        log.info("Delivery OTP verified for delivery user {} in company {} by {}",
                deliveryUserId, companyId, currentActor());
    }

    /** Sends the raw OTP over the company's configured SMS channel (Communication Center) —
     *  same mechanism {@code ManifestServiceImpl.sendOtpSms} uses for the driver dispatch
     *  OTP, duplicated rather than shared since {@code modules.shipment} must not depend on
     *  {@code modules.manifest} (see {@code ManifestServiceImpl}'s class doc). Falls back to
     *  log-only credentials when the company hasn't configured SMS at all. */
    private void sendOtpSms(UUID companyId, String mobile, String otp, int expiryMinutes) {
        Optional<CommunicationSetting> setting =
                communicationSettingService.findEnabled(companyId, CommunicationChannel.SMS);
        SmsProvider.SmsCredentials credentials = setting.map(s -> {
            Map<String, String> config = CommunicationConfigJson.read(objectMapper, s.getConfigJson());
            return new SmsProvider.SmsCredentials(s.getProvider(), config.get("apiUrl"), s.getSecret(),
                    config.get("senderId"));
        }).orElseGet(() -> new SmsProvider.SmsCredentials(null, null, null, null));

        String body = "Your OTP to receive shipments for delivery is %s. Valid for %d minute(s). "
                .formatted(otp, expiryMinutes) + "Do not share it with anyone.";
        try {
            smsProvider.send(new SmsProvider.SmsMessage(mobile, body), credentials);
        } catch (ProviderSendException e) {
            throw new BusinessRuleException("Could not send the OTP SMS: " + e.getMessage());
        }
    }

    private static String generateOtp() {
        return String.valueOf(1000 + OTP_RANDOM.nextInt(9000));
    }

    private static String maskMobile(String mobile) {
        return mobile.length() < 4 ? "****" : "*".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_UPDATE')")
    public Shipment deliver(UUID shipmentId, DeliverCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s — only an OUT_FOR_DELIVERY shipment "
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus())
                    + "can be delivered.");
        }
        requirePodForPartnerDelivery(shipment, companyId, command);
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("DeliveryAssignment", shipmentId));
        assignment.markDelivered(command.receiverName(), command.remarks(), command.otp());
        deliveryAssignmentRepository.save(assignment);
        recordAsset(shipmentId, companyId, ShipmentAssetType.POD, "SIGNATURE", command.signatureUrl());
        recordAsset(shipmentId, companyId, ShipmentAssetType.POD, "PHOTO", command.photoUrl());

        ShipmentStatus previous = shipment.getStatus();
        shipment.transitionTo(ShipmentStatus.DELIVERED);
        Shipment saved = shipmentRepository.save(shipment);
        appendHistory(saved, companyId, previous, ShipmentStatus.DELIVERED,
                command.remarks() == null || command.remarks().isBlank()
                        ? "Delivered to " + command.receiverName() : command.remarks().trim(),
                shipment.getDeliveryBranchId(), saved.getManifestId(), null);
        if (assignment.getDrsNumber() != null) {
            trailDrs(assignment.getDrsNumber(), "DRS_SHIPMENT_DELIVERED",
                    "DRS " + assignment.getDrsNumber() + ": shipment " + saved.getShipmentNumber()
                            + " delivered to " + command.receiverName(),
                    null, Map.of("drsNumber", assignment.getDrsNumber(), "shipmentNumber", saved.getShipmentNumber(),
                            "receiverName", String.valueOf(command.receiverName())));
        }
        auditService.record(AuditAction.SHIPMENT_DELIVERED, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "receiverName", command.receiverName()));
        eventPublisher.publishEvent(new ShipmentEvent.Delivered(saved.getId(), companyId, Instant.now()));

        PaymentMode paymentMode = paymentModeService.getById(saved.getPaymentModeId());
        // Direct Company Delivery (no deliveryBranchId — see DeliveryMode's own doc) has no
        // delivery branch wallet to debit at all, so COD's collected-cash debit below is
        // skipped for it, same as TO_PAY's own in-scan debit already never fires for it
        // (scanOneIn never runs on a Direct Company Delivery shipment — see
        // ManifestServiceImpl.dispatch/markPickedUpForDirectDelivery). That money is
        // deliberately not attributed to any branch, on direct request.
        if (paymentMode.isCollectAtDelivery() && saved.getDeliveryBranchId() != null) {
            // COD's amount is the consignee's, only real once actually collected here — TO_PAY
            // already debited its freight earlier, at in-scan (see scanOneIn), so it does not
            // repeat that debit on delivery. This is cash actually collected, a debit not a
            // commission, so it fires regardless of POD status, unlike the commission credits
            // creditDeliveryCommissionsIfEligible below.
            if (paymentMode.isCashOnDelivery()) {
                ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
                eventPublisher.publishEvent(new ShipmentEvent.CodCollectedAtDelivery(
                        saved.getId(), companyId, saved.getDeliveryBranchId(), saved.getShipmentNumber(),
                        charge.getNetAmount(), Instant.now()));
            }
        }

        // Collect-at-booking (PAID) commission normally credits at in-scan (see
        // publishInScanCommissionIfEarned/scanOneIn) — a Direct Company Delivery shipment
        // never gets a real in-scan, so it credits here instead, at the one moment every
        // Direct Company Delivery shipment does pass through. Booking-branch commission,
        // not delivery-branch — unaffected by there being no delivery branch.
        if (saved.getDeliveryBranchId() == null && paymentMode.isCollectAtBooking()) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(saved.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", saved.getId()));
            publishInScanCommissionIfEarned(saved, companyId, charge);
        }

        // Covers the common case: POD Auto Verification already reached PASS before this
        // shipment was delivered (verify() runs against OUT_FOR_DELIVERY, ahead of "Complete
        // Delivery"). If POD isn't approved yet, this is a no-op — markPodApproved credits
        // it later instead, once approval actually happens.
        creditDeliveryCommissionsIfEligible(saved, companyId);

        return saved;
    }

    // ------------------------------------------------------------- failed delivery (V135)

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('DELIVERY_UPDATE')")
    public DeliveryAttemptResult recordFailedDelivery(UUID shipmentId, FailedDeliveryCommand command) {
        UUID companyId = requireCompany();
        if (command == null || command.reason() == null) {
            throw new BusinessRuleException("Choose why the delivery failed.");
        }
        String remarks = command.remarks() == null || command.remarks().isBlank() ? null : command.remarks().trim();
        if (command.reason() == com.courier.modules.shipment.domain.DeliveryFailureReason.OTHER && remarks == null) {
            throw new BusinessRuleException("Describe the reason when choosing Other.");
        }
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (shipment.getStatus() != ShipmentStatus.OUT_FOR_DELIVERY) {
            throw new BusinessRuleException("Shipment %s is %s — only an OUT_FOR_DELIVERY shipment can have a "
                    .formatted(shipment.getShipmentNumber(), shipment.getStatus()) + "failed delivery attempt.");
        }
        DeliveryAssignment assignment = deliveryAssignmentRepository
                .findByShipmentIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("DeliveryAssignment", shipmentId));

        int attemptNo = (int) deliveryAttemptRepository.countByCompanyIdAndShipmentId(companyId, shipmentId) + 1;
        boolean rto = attemptNo >= MAX_DELIVERY_ATTEMPTS;
        String reasonText = failureReasonText(command.reason(), remarks);

        assignment.markFailed(reasonText);
        deliveryAssignmentRepository.save(assignment);

        // Where it waited for its DRS: a hub-direct shipment goes back to READY_FOR_MANIFEST,
        // same test assignOneOutForDelivery uses.
        boolean hubDirect = isHubDirect(shipment) || wentOutFromBookingHub(shipment);
        ShipmentStatus previous = shipment.getStatus();
        ShipmentStatus next = rto ? ShipmentStatus.RETURNED
                : (hubDirect ? ShipmentStatus.READY_FOR_MANIFEST : ShipmentStatus.IN_SCAN);
        shipment.transitionTo(next);
        Shipment saved = shipmentRepository.save(shipment);

        com.courier.modules.shipment.domain.DeliveryAttempt attempt =
                com.courier.modules.shipment.domain.DeliveryAttempt.builder()
                        .shipmentId(shipmentId)
                        .attemptNo(attemptNo)
                        .reason(command.reason())
                        .remarks(remarks)
                        .outcome(rto ? com.courier.modules.shipment.domain.DeliveryAttemptOutcome.RTO
                                : com.courier.modules.shipment.domain.DeliveryAttemptOutcome.RETRY)
                        .deliveryUserId(assignment.getDeliveryUserId())
                        .deliveryBranchId(assignment.getDeliveryBranchId())
                        .drsNumber(assignment.getDrsNumber())
                        .attemptedAt(Instant.now())
                        .build();
        attempt.setCompanyId(companyId);
        attempt = deliveryAttemptRepository.save(attempt);

        String history = rto
                ? "Returned to origin after %d failed delivery attempts. Last: %s".formatted(attemptNo, reasonText)
                : "Delivery attempt %d of %d failed: %s".formatted(attemptNo, MAX_DELIVERY_ATTEMPTS, reasonText);
        appendHistory(saved, companyId, previous, next, history,
                saved.getCurrentLocationId(), saved.getManifestId(), null);
        if (assignment.getDrsNumber() != null) {
            trailDrs(assignment.getDrsNumber(),
                    rto ? "DRS_SHIPMENT_RETURNED" : "DRS_SHIPMENT_FAILED",
                    "DRS " + assignment.getDrsNumber() + ": shipment " + saved.getShipmentNumber() + " — " + history,
                    null, Map.of("drsNumber", assignment.getDrsNumber(), "shipmentNumber", saved.getShipmentNumber(),
                            "reason", command.reason().name()));
        }
        auditService.record(rto ? AuditAction.SHIPMENT_RETURNED_TO_ORIGIN : AuditAction.SHIPMENT_DELIVERY_FAILED,
                ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "attemptNo", String.valueOf(attemptNo),
                        "reason", command.reason().name()));
        return new DeliveryAttemptResult(saved, attempt, MAX_DELIVERY_ATTEMPTS);
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<com.courier.modules.shipment.domain.DeliveryAttempt> listDeliveryAttempts(UUID shipmentId) {
        UUID companyId = requireCompany();
        loadOrThrow(shipmentId, companyId);
        return deliveryAttemptRepository.findByShipment(companyId, shipmentId);
    }

    private static String failureReasonText(com.courier.modules.shipment.domain.DeliveryFailureReason reason,
                                            String remarks) {
        String label = switch (reason) {
            case CUSTOMER_REFUSED -> "Customer refused";
            case ADDRESS_NOT_FOUND -> "Address not found";
            case CUSTOMER_UNAVAILABLE -> "Customer not available";
            case RESCHEDULE_REQUESTED -> "Customer asked for another day";
            case PAYMENT_NOT_READY -> "Payment not ready";
            case OTHER -> "Other";
        };
        return remarks == null ? label : label + " — " + remarks;
    }

    // ------------------------------------------------------------- manual override

    @Override
    @Transactional
    @PreAuthorize(OVERRIDE_WRITERS)
    public OverrideStatusResult overrideStatus(UUID shipmentId, OverrideStatusCommand command) {
        UUID companyId = requireCompany();
        if (!companySettingsService.get().isManualStatusOverrideEnabled()) {
            throw new BusinessRuleException("Manual status override is not enabled for this company "
                    + "— turn it on in Company Settings > Shipment first.");
        }
        if (command.reason() == null || command.reason().isBlank()) {
            throw new BusinessRuleException("A reason is required to override a shipment's status.");
        }
        if (command.targetStatus() == null) {
            throw new BusinessRuleException("A target status is required.");
        }

        Shipment shipment = loadOrThrow(shipmentId, companyId);
        ShipmentStatus previous = shipment.getStatus();
        ShipmentStatus target = command.targetStatus();
        if (previous.isTerminal()) {
            throw new BusinessRuleException("Shipment %s is %s, a final status — it cannot be "
                    .formatted(shipment.getShipmentNumber(), previous) + "overridden any further.");
        }
        if (previous == target) {
            throw new BusinessRuleException(
                    "Shipment %s is already %s.".formatted(shipment.getShipmentNumber(), target));
        }
        String reason = command.reason().trim();

        // Prefer the real service method when it covers this target — money/wallet/POD side
        // effects fire exactly as they would from the normal screen. Any precondition it
        // refuses (wrong current status, missing DeliveryAssignment, ...) falls through to the
        // raw write below instead of failing the whole call — an override must never block.
        try {
            switch (target) {
                case OUT_FOR_DELIVERY -> {
                    if (command.deliveryUserId() == null) {
                        throw new BusinessRuleException(
                                "A delivery user is required to override to OUT_FOR_DELIVERY.");
                    }
                    BulkMovementResult result = assignOutForDelivery(List.of(shipmentId), command.deliveryUserId(),
                            command.vehicleId(), command.fuelCost(), command.deliveryCharge());
                    MovementOutcome outcome = result.results().get(0);
                    if (!outcome.success()) {
                        throw new BusinessRuleException(outcome.message());
                    }
                    return new OverrideStatusResult(loadOrThrow(shipmentId, companyId), true, null);
                }
                case DELIVERED -> {
                    if (command.receiverName() == null || command.receiverName().isBlank()) {
                        throw new BusinessRuleException(
                                "A receiver name is required to override to DELIVERED.");
                    }
                    Shipment delivered = deliver(shipmentId, new DeliverCommand(command.receiverName(),
                            reason, command.otp(), command.signatureUrl(), command.photoUrl()));
                    return new OverrideStatusResult(delivered, true, null);
                }
                case CANCELLED -> {
                    return new OverrideStatusResult(cancel(shipmentId, reason), true, null);
                }
                default -> {
                    // No single-shipment real method covers this edge: DISPATCHED/IN_SCAN only
                    // ever happen as part of a manifest-wide Manifest Finalization dispatch (vehicle/driver, every
                    // shipment on that manifest together); BOOKED/READY_FOR_MANIFEST/
                    // MANIFEST_CREATED/RETURNED have no dedicated writer at all. Falls through.
                }
            }
        } catch (BusinessRuleException | ResourceNotFoundException preconditionNotMet) {
            // Real method exists but refused this shipment's current state — fall through.
        }

        shipment.forceStatus(target);
        Shipment saved = shipmentRepository.save(shipment);
        appendManualOverrideHistory(saved, companyId, previous, target, reason);
        auditService.record(AuditAction.SHIPMENT_STATUS_OVERRIDDEN, ENTITY, saved.getId(),
                Map.of("shipmentNumber", saved.getShipmentNumber(), "from", previous.name(),
                        "to", target.name(), "reason", reason));
        log.info("Shipment {} ({}) status manually force-overridden {} -> {} in company {} by {}: {}",
                saved.getShipmentNumber(), saved.getId(), previous, target, companyId, currentActor(), reason);

        String warning = previous + " -> " + target + " has no matching normal step, so no automatic "
                + "money/wallet/POD processing ran for this jump — check manually if needed.";
        return new OverrideStatusResult(saved, false, warning);
    }

    private void appendManualOverrideHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                                              ShipmentStatus status, String reason) {
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(shipment.getId())
                .manifestId(shipment.getManifestId())
                .status(status)
                .previousStatus(previous)
                .remarks("Manual override: " + reason)
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .manualOverride(true)
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);
        trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "STATUS_MANUAL_OVERRIDE",
                "Shipment " + shipment.getShipmentNumber() + " status manually overridden: " + reason,
                Map.of("status", String.valueOf(previous)), Map.of("status", status.name(), "reason", reason));
    }

    /**
     * Credits DRS charge, weight-based delivery commission and (for a collect-at-delivery
     * shipment) the booking branch's TO_PAY/COD commission — but only once, and only once
     * the shipment is both {@code DELIVERED} and {@code podApproved}. Called from {@link
     * #deliver} itself (POD already approved before delivery) and from {@link
     * #markPodApproved} (POD approved after delivery already happened) — whichever of the
     * two conditions is satisfied second is the one that actually triggers the credit.
     */
    private void creditDeliveryCommissionsIfEligible(Shipment shipment, UUID companyId) {
        if (shipment.getStatus() != ShipmentStatus.DELIVERED || !shipment.isPodApproved()
                || shipment.isCommissionCredited()) {
            return;
        }

        PaymentMode paymentMode = paymentModeService.getById(shipment.getPaymentModeId());
        if (paymentMode.isCollectAtDelivery() || "DELIVERED".equals(commissionCreditTrigger())) {
            ShipmentCharge charge = chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("ShipmentCharge", shipment.getId()));
            publishDeliveryCommissionIfEarned(shipment, companyId, charge);
        }

        // DRS charge and delivery-weight commission are both a *delivery branch's* own
        // configured rates, credited to that branch's wallet — a Direct Company Delivery
        // shipment has no delivery branch to own either rate or receive either credit, so
        // both are skipped for it entirely, on direct request (not deferred anywhere else).
        // No delivery-branch credit on a TBB shipment either; it is still marked done below, so a
        // later POD approval or payment-mode edit never credits it after the fact.
        if (shipment.getDeliveryBranchId() != null && !isTbb(paymentMode)) {
            // A Vendor is a delivery branch like any other here: its own DRS charge, delivery
            // commission and ODA amount are credited to its wallet (no separate rate-card accrual).
            // DRS = rate x total qty; delivery-weight commission = rate x max(ACTUAL weight, branch
            // minimum); ODA = the branch's fixed amount when the shipment carries an ODA charge.
            DeliveryCredits credits = deliveryCredits(shipment, companyId,
                    chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId).orElse(null));
            if (credits.drs().compareTo(BigDecimal.ZERO) > 0) {
                eventPublisher.publishEvent(new ShipmentEvent.DrsChargeApplicable(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        credits.drs(), Instant.now()));
            }
            if (credits.weight().compareTo(BigDecimal.ZERO) > 0) {
                eventPublisher.publishEvent(new ShipmentEvent.DeliveryWeightCommissionApplicable(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        credits.weight(), Instant.now()));
            }
            if (credits.oda().compareTo(BigDecimal.ZERO) > 0) {
                eventPublisher.publishEvent(new ShipmentEvent.OdaChargeApplicable(
                        shipment.getId(), companyId, shipment.getDeliveryBranchId(), shipment.getShipmentNumber(),
                        credits.oda(), Instant.now()));
            }
        }

        shipment.setCommissionCredited(true);
        shipmentRepository.save(shipment);
    }

    /**
     * A Vendor may only mark a shipment delivered with a POD photo on file —
     * sent with this call, or already captured (POD Auto Verification stores it before
     * "Complete Delivery"). Every other delivery branch keeps POD optional at this step.
     */
    private void requirePodForPartnerDelivery(Shipment shipment, UUID companyId, DeliverCommand command) {
        if (shipment.getDeliveryBranchId() == null) {
            return;
        }
        com.courier.modules.company.domain.Branch deliveryBranch = branchService.getById(shipment.getDeliveryBranchId());
        if (deliveryBranch.getBranchType() != com.courier.modules.company.domain.BranchType.PICKUP_DELIVERY_PARTNER) {
            return;
        }
        boolean photoOnFile = command.photoUrl() != null && !command.photoUrl().isBlank()
                || shipmentAssetRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId).stream()
                        .anyMatch(a -> a.getAssetType() == ShipmentAssetType.POD && "PHOTO".equals(a.getKind()));
        if (!photoOnFile) {
            throw new BusinessRuleException("A POD photo is required before a Vendor can mark "
                    + "shipment %s delivered. Upload the POD first.".formatted(shipment.getShipmentNumber()));
        }
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('SHIPMENT_UPDATE')")
    public void markPodApproved(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        if (!shipment.isPodApproved()) {
            shipment.setPodApproved(true);
            shipment = shipmentRepository.save(shipment);
            trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "SHIPMENT_POD_APPROVED",
                    "POD approved: " + shipment.getShipmentNumber(),
                    Map.of("podApproved", false), Map.of("podApproved", true));
        }
        creditDeliveryCommissionsIfEligible(shipment, companyId);
    }

    /** Persists one asset row if {@code url} is actually present — {@code deliver()} calls
     *  this once for signature and once for photo, either of which is commonly blank. */
    private void recordAsset(UUID shipmentId, UUID companyId, ShipmentAssetType type, String kind, String url) {
        if (url == null || url.isBlank()) {
            return;
        }
        shipmentAssetRepository.save(ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(type)
                .kind(kind)
                .assetUrl(url.trim())
                .build());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('SHIPMENT_UPDATE')")
    public ShipmentAsset attachPodAsset(UUID shipmentId, String kind, String url) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        ShipmentAsset asset = ShipmentAsset.builder()
                .shipmentId(shipmentId)
                .assetType(ShipmentAssetType.POD)
                .kind(kind)
                .assetUrl(url.trim())
                .build();
        ShipmentAsset saved = shipmentAssetRepository.save(asset);
        trail(EntityActivityRecorder.SHIPMENT, shipmentId, "SHIPMENT_POD_ATTACHED",
                "POD " + (kind == null ? "file" : kind.toLowerCase()) + " attached: " + shipment.getShipmentNumber(),
                null, Map.of("kind", kind == null ? "" : kind));
        return saved;
    }

    private static final Set<String> BOOKING_IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "heic");

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('SHIPMENT_UPDATE')")
    public String uploadShipmentImage(UUID shipmentId, UploadShipmentImageCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        String extension = extensionOf(command.filename());
        if (!BOOKING_IMAGE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images are accepted for a shipment photo.");
        }

        String key = "%s/%s/photo-%s.%s".formatted(companyId, shipmentId, UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "shipment-photo"));

        recordAsset(shipmentId, companyId, ShipmentAssetType.BOOKING, "PHOTO", stored.url());

        auditService.record(AuditAction.SHIPMENT_IMAGE_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber()));
        trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "SHIPMENT_PHOTO_UPLOADED",
                "Shipment photo uploaded: " + shipment.getShipmentNumber(), null, Map.of("kind", "PHOTO"));

        return stored.url();
    }

    @Override
    @Transactional
    // Role tier OR the menu-granted In Scan permission (MANIFEST_RECEIVE) — role-only ignored overrides.
    @PreAuthorize(WRITERS + " or hasAuthority('MANIFEST_RECEIVE') or hasAuthority('HUB_IN_SCAN')")
    public String uploadInScanPhoto(UploadInScanPhotoCommand command) {
        UUID companyId = requireCompany();

        String extension = extensionOf(command.filename());
        if (!BOOKING_IMAGE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images are accepted for an In Scan photo.");
        }

        String key = "%s/in-scan/photo-%s.%s".formatted(companyId, UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "in-scan-photo"));
        return stored.url();
    }

    private static final Set<String> POD_FILE_KINDS = Set.of("PHOTO", "SIGNATURE");

    /** Original-filename extension -> accepted, deliberately not the declared
     *  {@code Content-Type} header: browsers set that inconsistently for some video/HEIC
     *  variants, while the extension the user actually picked is what ends up in the S3
     *  key anyway. */
    private static final Set<String> POD_FILE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "heic", "mp4", "mov", "pdf");

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('SHIPMENT_UPDATE')")
    public String uploadPodFile(UUID shipmentId, UploadPodFileCommand command) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);

        String kind = command.kind() == null ? "" : command.kind().trim().toUpperCase();
        if (!POD_FILE_KINDS.contains(kind)) {
            throw new BusinessRuleException("File kind must be one of " + POD_FILE_KINDS + ".");
        }
        String extension = extensionOf(command.filename());
        if (!POD_FILE_EXTENSIONS.contains(extension)) {
            throw new BusinessRuleException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                    "Only JPEG/PNG/WEBP/HEIC images, MP4/MOV video, or PDF are accepted for "
                            + "proof of delivery.");
        }

        String key = "%s/%s/%s-%s.%s".formatted(companyId, shipmentId, kind.toLowerCase(),
                UUID.randomUUID(), extension);
        FileStoragePort.StoredFile stored = fileStoragePort.upload(new FileStoragePort.UploadRequest(
                command.content(), key, command.contentType(), "pod"));

        auditService.record(AuditAction.SHIPMENT_POD_UPLOADED, ENTITY, shipment.getId(),
                Map.of("shipmentNumber", shipment.getShipmentNumber(), "kind", kind));
        trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "SHIPMENT_POD_UPLOADED",
                "POD " + kind.toLowerCase() + " uploaded: " + shipment.getShipmentNumber(), null, Map.of("kind", kind));

        return stored.url();
    }

    private static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 || dot == filename.length() - 1 ? "" : filename.substring(dot + 1).toLowerCase();
    }

    // MANIFEST_CREATED doubles as "Manifest Creation Created" (V20, on direct request) — one
    // milestone, not two; see ShipmentStatus's own class doc.
    private static final Map<ShipmentStatus, String> TIMELINE_LABELS = Map.of(
            ShipmentStatus.BOOKED, "Booked",
            ShipmentStatus.MANIFEST_CREATED, "Manifest Creation Created",
            ShipmentStatus.DISPATCHED, "Dispatched",
            ShipmentStatus.IN_SCAN, "Received",
            ShipmentStatus.OUT_FOR_DELIVERY, "DRS",
            ShipmentStatus.DELIVERED, "Delivered");

    private static final List<ShipmentStatus> TIMELINE_ORDER = List.of(
            ShipmentStatus.BOOKED, ShipmentStatus.MANIFEST_CREATED,
            ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY,
            ShipmentStatus.DELIVERED);

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<TimelineStep> timeline(UUID shipmentId) {
        UUID companyId = requireCompany();
        Shipment shipment = loadOrThrow(shipmentId, companyId);
        List<ShipmentStatusHistory> log = historyRepository.findAllByShipmentIdWithinCompany(shipmentId, companyId);

        // Walk the log in order, one step per milestone reached, so a trip through a hub shows
        // both legs (manifest, dispatch, receive twice) instead of only the last of each.
        List<TimelineStep> steps = new ArrayList<>();
        for (ShipmentStatusHistory h : log) {
            // A row that changed no status (e.g. "Booked at changed to Customer") is no step.
            if (h.getPreviousStatus() != null && h.getPreviousStatus() == h.getStatus()) continue;
            ShipmentStatus milestone = h.getStatus();
            // A receive at an intermediate hub never writes IN_SCAN (the shipment goes
            // DISPATCHED -> READY_FOR_MANIFEST, see scanOneIn): it is that leg's Received step.
            if (milestone == ShipmentStatus.READY_FOR_MANIFEST
                    && h.getPreviousStatus() == ShipmentStatus.DISPATCHED) {
                milestone = ShipmentStatus.IN_SCAN;
            } else if (milestone == ShipmentStatus.MANIFEST_CREATED
                    && h.getPreviousStatus() == ShipmentStatus.DISPATCHED) {
                // Its manifest was cancelled on the road: that dispatch never happened.
                removeLastStep(steps, ShipmentStatus.DISPATCHED);
                continue;
            } else if (h.getPreviousStatus() == ShipmentStatus.MANIFEST_CREATED
                    && (milestone == ShipmentStatus.BOOKED || milestone == ShipmentStatus.READY_FOR_MANIFEST)) {
                // Removed from the manifest: that manifest step never happened.
                removeLastStep(steps, ShipmentStatus.MANIFEST_CREATED);
                continue;
            }
            if (!TIMELINE_ORDER.contains(milestone)) continue;
            steps.add(new TimelineStep(milestone, TIMELINE_LABELS.get(milestone),
                    h.getChangedAt(), h.getChangedBy(), true));
        }

        // The steps still ahead, after the last one reached, read Pending.
        int next = steps.isEmpty() ? 0 : TIMELINE_ORDER.indexOf(steps.get(steps.size() - 1).status()) + 1;
        for (ShipmentStatus status : TIMELINE_ORDER.subList(next, TIMELINE_ORDER.size())) {
            steps.add(new TimelineStep(status, TIMELINE_LABELS.get(status), null, null, false));
        }
        return steps;
    }

    private static void removeLastStep(List<TimelineStep> steps, ShipmentStatus status) {
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (steps.get(i).status() == status) {
                steps.remove(i);
                return;
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<DrsSummary> listDrs(LocalDate from, LocalDate to, UUID deliveryBranchId) {
        UUID companyId = requireCompany();
        LocalDate rangeFrom = from != null ? from : LocalDate.now().minusDays(30);
        LocalDate rangeTo = to != null ? to : LocalDate.now();
        List<DeliveryAssignment> rows = deliveryAssignmentRepository.findByCompanyAndAssignedAtBetween(
                companyId, rangeFrom.atStartOfDay(ZoneOffset.UTC).toInstant(),
                rangeTo.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        if (deliveryBranchId != null) {
            rows = rows.stream().filter(d -> deliveryBranchId.equals(d.getDeliveryBranchId())).toList();
        }

        return rows.stream()
                .collect(Collectors.groupingBy(d -> new DrsGroupKey(d.getDeliveryUserId(),
                        d.getDeliveryPersonName(), d.getDeliveryPersonMobile(), d.getDeliveryBranchId(), d.getAssignedAt().atZone(ZoneOffset.UTC).toLocalDate())))
                .entrySet().stream()
                .map(e -> {
                    long delivered = e.getValue().stream()
                            .filter(d -> d.getStatus() == DeliveryAssignmentStatus.DELIVERED).count();
                    long failed = e.getValue().stream()
                            .filter(d -> d.getStatus() == DeliveryAssignmentStatus.FAILED).count();
                    return new DrsSummary(e.getKey().deliveryUserId(), e.getKey().personName(), e.getKey().personMobile(),
                            e.getKey().deliveryBranchId(),
                            e.getKey().runDate(), representativeDrsNumber(e.getValue()), e.getValue().size(),
                            (int) delivered, e.getValue().size() - (int) delivered - (int) failed, (int) failed,
                            e.getValue().stream().map(DeliveryAssignment::getVendorId).filter(Objects::nonNull).findFirst().orElse(null));
                })
                .sorted(Comparator.comparing(DrsSummary::runDate).reversed())
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public DrsDetail getDrsDetail(UUID deliveryUserId, String personName, String personMobile,
                                  UUID deliveryBranchId, LocalDate runDate) {
        UUID companyId = requireCompany();
        List<DeliveryAssignment> assignments = deliveryAssignmentRepository.findByCompanyAndAssignedAtBetween(
                companyId, runDate.atStartOfDay(ZoneOffset.UTC).toInstant(),
                runDate.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant())
                .stream()
                .filter(d -> Objects.equals(d.getDeliveryUserId(), deliveryUserId)
                        && (deliveryUserId != null
                                || (Objects.equals(d.getDeliveryPersonName(), personName)
                                        && Objects.equals(d.getDeliveryPersonMobile(), personMobile)))
                        && Objects.equals(d.getDeliveryBranchId(), deliveryBranchId))
                .toList();
        if (assignments.isEmpty()) {
            throw new ResourceNotFoundException("DRS", deliveryUserId != null ? deliveryUserId : deliveryBranchId);
        }

        List<UUID> shipmentIds = assignments.stream().map(DeliveryAssignment::getShipmentId).toList();
        Map<UUID, Shipment> shipments = shipmentRepository.findAllByCompanyIdAndIdIn(companyId, shipmentIds)
                .stream().collect(Collectors.toMap(Shipment::getId, s -> s));
        Map<UUID, BigDecimal> netAmounts = chargeRepository.findByShipmentIdIn(shipmentIds).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, ShipmentCharge::getNetAmount));
        Map<UUID, String> ewayBillNumbers = ewayBillNumbersFor(shipmentIds);

        List<DrsShipmentRow> rows = assignments.stream()
                .map(a -> {
                    Shipment s = shipments.get(a.getShipmentId());
                    if (s == null) return null;
                    return new DrsShipmentRow(s.getId(), s.getShipmentNumber(), s.getTrackingNumber(),
                            s.getReceiverName(), s.getReceiverAddress(), s.getReceiverContact(), s.getPaymentModeId(),
                            netAmounts.get(s.getId()), s.getStatus(), a.getDeliveredAt(),
                            ewayBillNumbers.get(s.getId()), s.getFromCity(), s.getToCity(),
                            s.getNumberOfPackages(), s.getActualWeight(), s.getSenderName());
                })
                .filter(Objects::nonNull)
                .toList();
        return new DrsDetail(deliveryUserId, personName, personMobile, deliveryBranchId, runDate, representativeDrsNumber(assignments), rows,
                assignments.stream().map(DeliveryAssignment::getVendorId).filter(Objects::nonNull).findFirst().orElse(null),
                totalHireCharge(assignments),
                assignments.stream().map(DeliveryAssignment::getVehicleId).filter(Objects::nonNull).distinct().toList());
    }

    /** {@code assignments} is already ordered newest-first (the repository query's own
     *  {@code order by assignedAt desc}) — the most recently generated number in the group
     *  represents the run; null once no assignment in it carries one (pre-V31 rows only). */
    private String representativeDrsNumber(List<DeliveryAssignment> assignments) {
        return assignments.stream().map(DeliveryAssignment::getDrsNumber)
                .filter(Objects::nonNull).findFirst().orElse(null);
    }

    private record DrsGroupKey(UUID deliveryUserId, String personName, String personMobile, UUID deliveryBranchId, LocalDate runDate) {
    }

    // ------------------------------------------------------------- cross-module

    /** MSRTC's booking-time delivery branch: mandatory, a different branch from the booking
     *  one, and never combined with Crossing (MSRTC only moves branch to branch). */
    private UUID requireMsrtcDeliveryBranch(UUID companyId, UUID bookingBranchId, UUID deliveryBranchId,
                                            boolean crossing) {
        if (crossing) {
            throw new BusinessRuleException("An MSRTC shipment goes branch to branch — Crossing is not available.");
        }
        if (deliveryBranchId == null) {
            throw new BusinessRuleException("An MSRTC shipment needs a delivery branch.");
        }
        if (deliveryBranchId.equals(bookingBranchId)) {
            throw new BusinessRuleException("The delivery branch must be a different branch from the booking branch.");
        }
        // Through the company-wide lookup, not BranchService.getById: that one is scoped to
        // the caller's own branch, and a branch desk must be able to book to another branch.
        return branchLookup.findBranch(deliveryBranchId, companyId)
                .filter(com.courier.modules.shipment.domain.BranchLookupPort.BranchRef::active)
                .orElseThrow(() -> new BusinessRuleException("The delivery branch was not found or is inactive."))
                .branchId();
    }

    /**
     * Route validation, serviceability and rate matching are all the Pricing Engine's own
     * job — this is the one call that covers all three of the brief's "Serviceability
     * Check", "Route Validation" and "Pricing Engine" workflow steps, since {@link
     * PricingEngine#calculate} already performs every one of them internally. Calling
     * {@code RouteService}/{@code RateService} separately first would duplicate logic
     * Pricing already owns — see {@code MEMORY/modules/shipment-booking.md}.
     *
     * <p>{@code actualWeight} passed here is this module's own already-computed
     * <b>chargeable</b> weight, with no dimensions — {@code ChargeableWeightCalculator
     * .calculate(chargeableWeight, 0) == chargeableWeight}, so the Pricing Engine's own
     * internal volumetric/chargeable recomputation is a no-op and the weight it prices
     * against is exactly the one this module already derived from the item grid.
     *
     * <p>Falling back to the company's distance+weight Freight Factor grid when no
     * route/rate is available for this lane is the Pricing Engine's own job now (any
     * caller of {@link PricingEngine#calculate} gets it, not just this one) — see {@code
     * PricingEngineImpl.priceByDistanceAndWeight}.
     */
    private PricingResult priceIt(UUID bookingBranchId, UUID deliveryBranchId,
                                  String pickupPincode, String deliveryPincode,
                                  UUID serviceTypeId, UUID packageTypeId, UUID paymentModeId,
                                  BigDecimal chargeableWeight, BigDecimal declaredValue,
                                  LocalDate bookingDate, BigDecimal freightFactorOverride,
                                  BigDecimal totalActualWeight, Integer numberOfPackages,
                                  BigDecimal minimumChargeableWeight) {
        PricingCommand command = new PricingCommand(bookingBranchId, deliveryBranchId,
                pickupPincode, deliveryPincode, serviceTypeId, packageTypeId, paymentModeId,
                chargeableWeight, null, null, null, declaredValue, bookingDate, null, null,
                freightFactorOverride, totalActualWeight, numberOfPackages, minimumChargeableWeight);
        return pricingEngine.calculate(command);
    }

    private void requireSufficientBalance(UUID bookingBranchId, BigDecimal required, boolean onBehalf) {
        // A hub has no wallet: nothing to check.
        if (walletService.walletNotApplicable(bookingBranchId)) {
            return;
        }
        Wallet wallet = walletOf(bookingBranchId, onBehalf);
        if (wallet.getAvailableBalance().compareTo(required) < 0) {
            throw new BusinessRuleException(
                    "Insufficient wallet balance: available %s, required %s."
                            .formatted(wallet.getAvailableBalance().toPlainString(),
                                    required.toPlainString()));
        }
    }

    /** The booking branch's wallet. On behalf of a branch the hub login may not read it through the
     *  own-branch guard, so it is read directly — the right to book for it was checked in onBehalf(). */
    private Wallet walletOf(UUID bookingBranchId, boolean onBehalf) {
        return onBehalf ? walletService.getOrCreateForBranch(bookingBranchId) : walletService.getForBranch(bookingBranchId);
    }

    // ------------------------------------------------------------------- Book on behalf of

    /** A hub booking for another branch: the hub holds the parcel, the branch pays and earns. */
    private record OnBehalf(com.courier.modules.company.domain.Branch hub,
                            com.courier.modules.company.domain.Branch branch) {
    }

    /**
     * Checks a "Book on behalf of" request; null when there is none (or it names the hub itself). Only
     * a hub may book on behalf of a branch: the booking branch sent must be a HUB, and a non-admin must
     * be placed at that hub. Company Admin acting as the hub ("Book as branch / hub") may too.
     */
    private OnBehalf onBehalf(CreateShipmentCommand command) {
        UUID branchId = command.onBehalfOfBranchId();
        if (branchId == null || branchId.equals(command.bookingBranchId())) {
            return null;
        }
        if (command.bookingBranchId() == null) {
            throw new BusinessRuleException("A shipment needs a booking branch.");
        }
        com.courier.modules.company.domain.Branch hub = branchService.getById(command.bookingBranchId());
        if (hub.getBranchType() != com.courier.modules.company.domain.BranchType.HUB) {
            throw new BusinessRuleException("Only a hub can book on behalf of another branch.");
        }
        // Some users are assigned a hub only, with no branch.
        if (!isCallerAtHub(hub.getId())) {
            throw new BusinessRuleException("Only a hub can book on behalf of another branch.");
        }
        com.courier.modules.company.domain.Branch branch = branchService.getByIdInCompany(branchId);
        // Owner, 2027-01-02: only branches, CPs and vendors, never a hub.
        if (branch.getBranchType() == com.courier.modules.company.domain.BranchType.HUB) {
            throw new BusinessRuleException("Book on behalf of is for branches, CPs and vendors, not hubs.");
        }
        if (!branch.isActive()) {
            throw new BusinessRuleException("%s is not active, so nothing can be booked for it."
                    .formatted(branch.getBranchName()));
        }
        return new OnBehalf(hub, branch);
    }

    private static String onBehalfRemark(OnBehalf onBehalf) {
        return "Booked by %s on behalf of %s".formatted(onBehalf.hub().getBranchName(),
                onBehalf.branch().getBranchName());
    }

    /** Under "first in-scan at a hub", the booking branch's commission for a parcel that is at a hub
     *  without an in-scan there (booked there on its behalf). Other triggers wait as usual. */
    private void creditHubArrivalCommission(Shipment shipment, UUID companyId) {
        chargeRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .ifPresent(charge -> creditHubArrivalCommission(shipment, companyId, charge));
    }

    private void creditHubArrivalCommission(Shipment shipment, UUID companyId, ShipmentCharge charge) {
        if ("HUB_IN_SCAN".equals(commissionCreditTrigger())) {
            publishInScanCommissionIfEarned(shipment, companyId, charge);
        }
    }

    /**
     * {@code PackageType.maxWeightKg} — "refuse a booking above this, if set" is that
     * master's own documented rule, otherwise unenforced anywhere until a caller actually
     * books against it. Read-only; this module adds no ceiling of its own.
     */
    private void requireWithinPackageTypeCeiling(UUID packageTypeId, BigDecimal actualWeight) {
        if (packageTypeId == null) {
            return;
        }
        PackageType packageType = packageTypeService.getById(packageTypeId);
        BigDecimal ceiling = packageType.getMaxWeightKg();
        if (ceiling != null && actualWeight.compareTo(ceiling) > 0) {
            throw new BusinessRuleException(
                    "Actual weight %s kg exceeds the %s kg maximum for package type %s."
                            .formatted(actualWeight.toPlainString(), ceiling.toPlainString(),
                                    packageType.getCode()));
        }
    }

    private LocalDate expectedDeliveryDate(LocalDate bookingDate, ServiceType serviceType) {
        Integer days = serviceType.getDeliveryDays();
        return days == null ? null : bookingDate.plusDays(days);
    }

    // ------------------------------------------------------------------- weight

    /** {@code minimumChargeable} is the floor the chargeable weight was taken against (the
     *  business customer's own minimum, else the company's), handed on to the Pricing Engine. */
    private record WeightSummary(BigDecimal actualWeight, BigDecimal volumetricWeight,
                                 BigDecimal chargeableWeight, BigDecimal minimumChargeable) {
    }

    /** Everything {@code EwayBillService.generatePartAForShipment} needs beyond the
     *  user-typed {@code EwayBillDataCommand} — consignor/consignee identity and a short
     *  product description, all already on hand from the shipment being booked/edited.
     *  Product description is a short join of item names since {@code ShipmentItem} has
     *  no free-text description field of its own; "General cargo" when every item is
     *  unnamed, since Part-A needs some non-blank description. */
    private EwayBillService.ShipmentEwayBillContext ewayBillContext(Shipment shipment, List<ShipmentItem> items,
            List<ShipmentInvoice> invoices, EwayBillDataCommand ewayBill) {
        UUID invoiceId = invoiceFor(invoices, ewayBill == null ? null : ewayBill.invoiceNumber());
        List<ShipmentItem> billItems = invoiceId == null ? items : items.stream()
                .filter(i -> i.getInvoiceId() == null || invoiceId.equals(i.getInvoiceId()))
                .toList();
        String productDescription = billItems.stream()
                .map(ShipmentItem::getItemName)
                .filter(name -> name != null && !name.isBlank())
                .distinct()
                .limit(3)
                .collect(Collectors.joining(", "));
        List<EwayBillService.GoodsLine> lines = billItems.stream()
                .map(i -> new EwayBillService.GoodsLine(i.getItemName(), i.getHsnCode(),
                        BigDecimal.valueOf(i.getQuantity() == null ? 1 : i.getQuantity()),
                        i.getQuantityUnit() == null ? null : i.getQuantityUnit().name(),
                        i.getTaxableValue(), i.getCgstRate(), i.getSgstRate(), i.getIgstRate(), i.getCessRate()))
                .toList();
        return new EwayBillService.ShipmentEwayBillContext(shipment.getSenderName(), shipment.getSenderAddress(),
                shipment.getPickupPincode(), shipment.getReceiverName(), shipment.getReceiverAddress(),
                shipment.getDeliveryPincode(),
                productDescription.isBlank() ? "General cargo" : productDescription,
                new EwayBillService.PartyGst(shipment.getSenderGstin(), shipment.getSenderTradeName(),
                        shipment.getSenderPlace(), shipment.getSenderStateCode()),
                new EwayBillService.PartyGst(shipment.getReceiverGstin(), shipment.getReceiverTradeName(),
                        shipment.getReceiverPlace(), shipment.getReceiverStateCode()),
                invoiceId, lines, Math.max(1, invoices == null ? 0 : invoices.size()));
    }

    // -------------------------------------------------------------- GST data (E-Way Bill Phase 1)

    private static final Set<String> INVOICE_DOCUMENT_TYPES = Set.of(
            "INVOICE", "BILL_OF_SUPPLY", "DELIVERY_CHALLAN", "BILL_OF_ENTRY", "CREDIT_NOTE", "OTHERS");

    private static com.courier.shared.gst.QuantityUnit parseQuantityUnit(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return com.courier.shared.gst.QuantityUnit.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such quantity unit: " + raw
                    + ". Use a GST unit code such as NOS, KGS or BOX.");
        }
    }

    /** An E-Way Bill this system will make needs an HSN code on every goods line. Not when the
     *  desk typed an E-Way Bill number the consignor already made: the lines are on that bill. */
    private static void requireHsnForEwayBill(boolean ewayBillRequired, EwayBillDataCommand ewayBill,
                                              List<ShipmentItem> items) {
        if (!ewayBillRequired || (ewayBill != null && ewayBill.ewayBillNumber() != null
                && !ewayBill.ewayBillNumber().isBlank())) {
            return;
        }
        List<String> missing = items.stream().filter(i -> i.getHsnCode() == null)
                .map(ShipmentItem::getItemName).toList();
        if (!missing.isEmpty()) {
            throw new BusinessRuleException("An E-Way Bill is required, so every item needs an HSN code. Missing on: "
                    + String.join(", ", missing)
                    + ". Or enter the E-Way Bill number if the consignor already made it.");
        }
    }

    /** Party GSTIN, trade name, place and GST state code onto the shipment. A GSTIN typed in the
     *  E-Way Bill block counts when the GST block gives none. URP and blank both mean unregistered
     *  (stored as null). The state code is the GSTIN's own, else the pincode's. On an edit that
     *  sends no GST block, stored names and GSTINs stay; only the state code follows the pincode. */
    private void applyPartyGst(Shipment shipment, ShipmentGstCommand gst, EwayBillDataCommand ewayBill,
                               boolean update) {
        ShipmentGstCommand.Party consignor = gst == null ? null : gst.consignor();
        ShipmentGstCommand.Party consignee = gst == null ? null : gst.consignee();
        String ewbConsignor = ewayBill == null ? null : ewayBill.consignorGstin();
        String ewbConsignee = ewayBill == null ? null : ewayBill.consigneeGstin();
        if (!update || consignor != null || ewbConsignor != null) {
            shipment.setSenderGstin(registeredGstin(
                    firstNonBlank(consignor == null ? null : consignor.gstin(), ewbConsignor)));
        }
        if (!update || consignee != null || ewbConsignee != null) {
            shipment.setReceiverGstin(registeredGstin(
                    firstNonBlank(consignee == null ? null : consignee.gstin(), ewbConsignee)));
        }
        if (consignor != null) {
            shipment.setSenderTradeName(consignor.tradeName());
            shipment.setSenderPlace(consignor.place());
        }
        if (consignee != null) {
            shipment.setReceiverTradeName(consignee.tradeName());
            shipment.setReceiverPlace(consignee.place());
        }
        shipment.setSenderStateCode(stateCode(shipment.getSenderGstin(), shipment.getPickupPincode()));
        shipment.setReceiverStateCode(stateCode(shipment.getReceiverGstin(), shipment.getDeliveryPincode()));
    }

    private static String registeredGstin(String raw) {
        String gstin = com.courier.shared.gst.Gstin.normalize(raw);
        return gstin == null || com.courier.shared.gst.Gstin.isUnregistered(gstin) ? null : gstin;
    }

    private String stateCode(String gstin, String pincode) {
        return com.courier.shared.gst.Gstin.stateCode(gstin)
                .or(() -> gstStateLookup.gstStateCodeForPincode(pincode))
                .orElse(null);
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }

    /** The invoices a booking states: the GST block's list; else the E-Way Bill block's one invoice;
     *  else the shipment's own invoice number when it is a single plain number. Not yet saved. */
    private static List<ShipmentInvoice> desiredInvoices(ShipmentGstCommand gst, EwayBillDataCommand ewayBill,
                                                         BigDecimal invoiceValue, String shipmentInvoiceNumber) {
        List<ShipmentInvoice> out = new ArrayList<>();
        if (gst != null && gst.invoices() != null && !gst.invoices().isEmpty()) {
            int order = 0;
            for (ShipmentGstCommand.Invoice i : gst.invoices()) {
                out.add(newInvoice(i.invoiceNumber(), i.invoiceDate(), i.invoiceValue(), i.documentType(),
                        i.ewayBillNumber(), order++));
            }
        } else if (ewayBill != null && ewayBill.invoiceNumber() != null && !ewayBill.invoiceNumber().isBlank()) {
            // One invoice: the E-Way Bill block's number is that invoice's own.
            out.add(newInvoice(ewayBill.invoiceNumber(), ewayBill.invoiceDate(), invoiceValue,
                    ewayBill.documentType(), ewayBill.ewayBillNumber(), 0));
        } else if (shipmentInvoiceNumber != null && !shipmentInvoiceNumber.isBlank()
                && shipmentInvoiceNumber.trim().length() <= 50 && !shipmentInvoiceNumber.contains("(")) {
            out.add(newInvoice(shipmentInvoiceNumber, null, invoiceValue, null, null, 0));
        }
        requireDistinctNumbers(out);
        requireInvoiceTotal(out, invoiceValue);
        return out;
    }

    private static ShipmentInvoice newInvoice(String number, java.time.LocalDate date, BigDecimal value,
                                              String documentType, String ewayBillNumber, int order) {
        String type = documentType == null || documentType.isBlank() ? "INVOICE"
                : documentType.trim().toUpperCase(java.util.Locale.ROOT);
        if (!INVOICE_DOCUMENT_TYPES.contains(type)) {
            throw new BusinessRuleException("No such invoice document type: " + documentType);
        }
        ShipmentInvoice invoice = ShipmentInvoice.builder().invoiceNumber(number).invoiceDate(date)
                .invoiceValue(value).documentType(type).ewayBillNumber(ewayBillNumber).sortOrder(order).build();
        invoice.applyInvariants();
        return invoice;
    }

    /** Owner rule (2027-01-02): every invoice over the company's E-Way Bill limit carries its own
     *  E-Way Bill No. Same test as the shipment's ({@code EwayBillService.isRequired}: strictly over
     *  the limit). An invoice with no value of its own is not checked here; the shipment's own
     *  E-Way Bill gate still covers the total. */
    private void requireInvoiceEwayNumbers(List<ShipmentInvoice> invoices) {
        java.text.NumberFormat inr = java.text.NumberFormat.getIntegerInstance(
                java.util.Locale.forLanguageTag("en-IN"));
        for (ShipmentInvoice i : invoices) {
            if (i.getEwayBillNumber() == null && ewayBillService.isRequired(i.getInvoiceValue())) {
                throw new BusinessRuleException("Invoice " + i.getInvoiceNumber() + " is ₹"
                        + inr.format(i.getInvoiceValue()) + ": enter its E-Way Bill No (12 or 14 digits).");
            }
        }
    }

    private static void requireDistinctNumbers(List<ShipmentInvoice> invoices) {
        Set<String> seen = new java.util.HashSet<>();
        for (ShipmentInvoice i : invoices) {
            if (!seen.add(i.getInvoiceNumber().toUpperCase(java.util.Locale.ROOT))) {
                throw new BusinessRuleException("Invoice " + i.getInvoiceNumber() + " is listed twice.");
            }
        }
    }

    /** With several invoices that all carry a value, they must add up to the shipment's
     *  invoice value (when given). */
    private static void requireInvoiceTotal(List<ShipmentInvoice> invoices, BigDecimal invoiceValue) {
        if (invoices.size() < 2 || invoiceValue == null
                || invoices.stream().anyMatch(i -> i.getInvoiceValue() == null)) {
            return;
        }
        BigDecimal sum = invoices.stream().map(ShipmentInvoice::getInvoiceValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (sum.compareTo(invoiceValue) != 0) {
            throw new BusinessRuleException("The invoices add up to " + sum.stripTrailingZeros().toPlainString()
                    + " but the invoice value is " + invoiceValue.stripTrailingZeros().toPlainString() + ".");
        }
    }

    /** "INV-1" for one invoice; "INV-1 (₹5,000), INV-2 (₹3,000)" for several, as Quick Booking writes it. */
    private static String invoiceDisplayText(List<ShipmentInvoice> invoices) {
        if (invoices.size() == 1) {
            return invoices.get(0).getInvoiceNumber();
        }
        java.text.NumberFormat inr = java.text.NumberFormat.getIntegerInstance(
                java.util.Locale.forLanguageTag("en-IN"));
        String text = invoices.stream()
                .map(i -> i.getInvoiceValue() == null ? i.getInvoiceNumber()
                        : i.getInvoiceNumber() + " (₹" + inr.format(i.getInvoiceValue()) + ")")
                .collect(Collectors.joining(", "));
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private void saveNewInvoices(Shipment shipment, UUID companyId, List<ShipmentInvoice> invoices) {
        for (ShipmentInvoice invoice : invoices) {
            invoice.setCompanyId(companyId);
            invoice.setShipmentId(shipment.getId());
            invoiceRepository.save(invoice);
        }
    }

    /** An edit's invoices. No GST invoices and no E-Way Bill invoice sent: the stored ones stay.
     *  Otherwise stored rows are matched by number (kept, so their ids and links survive),
     *  updated, added or removed to match. */
    private List<ShipmentInvoice> reconcileInvoices(Shipment shipment, UUID companyId, ShipmentGstCommand gst,
                                                    EwayBillDataCommand ewayBill, BigDecimal invoiceValue) {
        List<ShipmentInvoice> stored = invoiceRepository.findAllByShipmentIdWithinCompany(shipment.getId(), companyId);
        boolean sentInvoices = gst != null && gst.invoices() != null && !gst.invoices().isEmpty();
        boolean sentEwayInvoice = ewayBill != null && ewayBill.invoiceNumber() != null
                && !ewayBill.invoiceNumber().isBlank();
        if (!sentInvoices && !sentEwayInvoice) {
            return stored;
        }
        List<ShipmentInvoice> desired = desiredInvoices(gst, ewayBill, invoiceValue, null);
        Map<String, ShipmentInvoice> byNumber = new java.util.HashMap<>();
        stored.forEach(i -> byNumber.put(i.getInvoiceNumber().toUpperCase(java.util.Locale.ROOT), i));
        List<ShipmentInvoice> result = new ArrayList<>();
        for (ShipmentInvoice want : desired) {
            ShipmentInvoice row = byNumber.remove(want.getInvoiceNumber().toUpperCase(java.util.Locale.ROOT));
            if (row == null) {
                row = want;
                row.setCompanyId(companyId);
                row.setShipmentId(shipment.getId());
            } else {
                row.setInvoiceNumber(want.getInvoiceNumber());
                row.setInvoiceDate(want.getInvoiceDate());
                row.setInvoiceValue(want.getInvoiceValue());
                row.setDocumentType(want.getDocumentType());
                row.setSortOrder(want.getSortOrder());
                // Not sent (an older client, or a screen without the box): the stored number stays.
                if (want.getEwayBillNumber() != null) {
                    row.setEwayBillNumber(want.getEwayBillNumber());
                }
            }
            result.add(row);
        }
        requireInvoiceEwayNumbers(result);
        result.replaceAll(invoiceRepository::save);
        invoiceRepository.deleteAll(byNumber.values());
        return result;
    }

    /** Ties each item to the invoice its command names; with exactly one invoice, an item that
     *  names none is on it. */
    private static void linkItemsToInvoices(List<ShipmentItem> items, List<ShipmentItemCommand> commands,
                                            List<ShipmentInvoice> invoices) {
        if (invoices.isEmpty()) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            String named = commands != null && i < commands.size() ? commands.get(i).invoiceNumber() : null;
            if (named == null || named.isBlank()) {
                if (invoices.size() == 1) {
                    items.get(i).setInvoiceId(invoices.get(0).getId());
                }
                continue;
            }
            UUID id = invoiceFor(invoices, named);
            if (id == null) {
                throw new BusinessRuleException("Item '" + items.get(i).getItemName() + "' names invoice " + named
                        + ", which is not one of this shipment's invoices.");
            }
            items.get(i).setInvoiceId(id);
        }
    }

    /** The invoice with this number; with no number given, the only invoice if there is exactly one. */
    private static UUID invoiceFor(List<ShipmentInvoice> invoices, String number) {
        if (number == null || number.isBlank()) {
            return invoices.size() == 1 ? invoices.get(0).getId() : null;
        }
        return invoices.stream().filter(i -> i.getInvoiceNumber().equalsIgnoreCase(number.trim()))
                .map(ShipmentInvoice::getId).findFirst().orElse(null);
    }

    /** An edit whose item line carries no GST data at all keeps the GST data of the stored line
     *  at the same position, when that line has the same name: edit screens that do not show
     *  HSN / tax must not wipe it. */
    private static void carryOverItemGst(List<ShipmentItem> stored, List<ShipmentItem> incoming) {
        for (int i = 0; i < incoming.size() && i < stored.size(); i++) {
            ShipmentItem in = incoming.get(i);
            ShipmentItem old = stored.get(i);
            boolean bare = in.getHsnCode() == null && in.getQuantityUnit() == null && in.getTaxableValue() == null
                    && in.getCgstRate() == null && in.getSgstRate() == null && in.getIgstRate() == null
                    && in.getCessRate() == null;
            if (bare && Objects.equals(in.getItemName(), old.getItemName())) {
                in.setHsnCode(old.getHsnCode());
                in.setQuantityUnit(old.getQuantityUnit());
                in.setTaxableValue(old.getTaxableValue());
                in.setCgstRate(old.getCgstRate());
                in.setSgstRate(old.getSgstRate());
                in.setIgstRate(old.getIgstRate());
                in.setCessRate(old.getCessRate());
                in.setInvoiceId(old.getInvoiceId());
            }
        }
    }

    private List<ShipmentItem> buildItems(List<ShipmentItemCommand> commands,
                                          BigDecimal fallbackWeight, BigDecimal fallbackLength,
                                          BigDecimal fallbackWidth, BigDecimal fallbackHeight) {
        List<ShipmentItemCommand> effective = (commands == null || commands.isEmpty())
                ? List.of(new ShipmentItemCommand("Package", 1, fallbackWeight, fallbackLength,
                        fallbackWidth, fallbackHeight, null, false, false))
                : commands;

        List<ShipmentItem> items = new ArrayList<>(effective.size());
        for (ShipmentItemCommand c : effective) {
            ShipmentItem item = ShipmentItem.builder()
                    .itemName(c.itemName())
                    .quantity(c.quantity() == null ? 1 : c.quantity())
                    .weight(c.weight())
                    .lengthCm(c.lengthCm())
                    .widthCm(c.widthCm())
                    .heightCm(c.heightCm())
                    .declaredValue(c.declaredValue())
                    .fragile(Boolean.TRUE.equals(c.fragile()))
                    .dangerousGoods(Boolean.TRUE.equals(c.dangerousGoods()))
                    .hsnCode(c.hsnCode())
                    .quantityUnit(parseQuantityUnit(c.quantityUnit()))
                    .taxableValue(c.taxableValue())
                    .cgstRate(c.cgstRate())
                    .sgstRate(c.sgstRate())
                    .igstRate(c.igstRate())
                    .cessRate(c.cessRate())
                    .build();
            item.applyInvariants();
            items.add(item);
        }
        return items;
    }

    /**
     * Sums the item grid using the Pricing Engine's own reusable weight utilities —
     * {@link WeightCalculator#normalise}, {@link VolumetricCalculator#calculate} and
     * {@link ChargeableWeightCalculator#calculate} — rather than reimplementing the
     * volumetric formula here. {@code item.getWeight()} is the row's own total (not
     * multiplied by quantity — an operator weighing a packed carton enters what the
     * scale says, not a per-unit figure); each item's own dimensions still contribute
     * their own volumetric weight multiplied by quantity, since L/W/H describe one unit.
     * A shipment with no captured dimensions on any item prices on actual weight alone,
     * the same "not refused" rule {@code VolumetricCalculator} documents for a single
     * parcel.
     *
     * <p>Chargeable weight never prices below the company's own {@code
     * CompanySettings.defaultChargeableWeightKg} — a real pricing floor, not just the
     * item grid's booking-screen prefill: a 10kg actual/volumetric shipment still prices
     * at the company's 15kg minimum, while a 16kg one prices at its own 16kg. A business
     * customer's own {@code Customer.minChargeableWeightKg}, when set, replaces the company
     * minimum (lower or higher) — see {@link #minimumChargeableFor}.
     */
    private WeightSummary summariseWeight(List<ShipmentItem> items, UUID businessCustomerId) {
        com.courier.modules.customer.domain.Customer customer = businessCustomer(businessCustomerId);
        BigDecimal divisor = volumetricDivisorFor(customer);
        BigDecimal actual = BigDecimal.ZERO;
        BigDecimal volumetric = BigDecimal.ZERO;
        for (ShipmentItem item : items) {
            int quantity = item.getQuantity() == null ? 1 : item.getQuantity();
            actual = actual.add(item.getWeight());
            BigDecimal itemVolumetric = VolumetricCalculator.calculate(
                    item.getLengthCm(), item.getWidthCm(), item.getHeightCm(), divisor);
            volumetric = volumetric.add(itemVolumetric.multiply(BigDecimal.valueOf(quantity)));
        }
        BigDecimal normalisedActual = WeightCalculator.normalise(actual);
        BigDecimal normalisedVolumetric = WeightCalculator.normalise(volumetric);
        BigDecimal minimumChargeable = minimumChargeableFor(customer);
        BigDecimal chargeable = ChargeableWeightCalculator.calculate(
                normalisedActual, normalisedVolumetric, minimumChargeable);
        return new WeightSummary(normalisedActual, normalisedVolumetric, chargeable, minimumChargeable);
    }

    /** {@code FreightCalculationResult.weightSlabLabel} of a freight priced at a typed Rate/KG. */
    private static final String MANUAL_RATE_LABEL = "Manual rate";

    /** Cubic centimetres in a cubic foot as the business counts it: 30 x 30 x 30 (not 30.48^3). */
    private static final BigDecimal CM3_PER_CUBIC_FOOT = new BigDecimal(27000);

    /** The cm3-per-kg divisor for volumetric weight. A business (TBB) customer's booking weighs
     *  volume as L x B x H / 27000 x CFT (its own, else 6), i.e. a divisor of 27000 / CFT; a
     *  booking without one uses the company's standard divisor. */
    private BigDecimal volumetricDivisorFor(com.courier.modules.customer.domain.Customer customer) {
        if (customer != null) {
            return CM3_PER_CUBIC_FOOT.divide(customer.effectiveCft(), 6, java.math.RoundingMode.HALF_UP);
        }
        return pricingProperties.toConfiguration().volumetricDivisor();
    }

    /** The Pricing Engine minimum for a chargeable weight that is already final — the stored
     *  weight (floored when it was booked or last weight-edited) or {@link #planWeight}'s
     *  freshly floored one. Zero, so the engine never floors it again at a minimum that has
     *  changed since (a raised customer minimum must not reprice an older 15 kg shipment at 25 kg
     *  while its chargeable weight stays 15). */
    private static final BigDecimal STORED_WEIGHT_FINAL = BigDecimal.ZERO;

    /** The booking's business customer, or null when it has none. */
    private com.courier.modules.customer.domain.Customer businessCustomer(UUID businessCustomerId) {
        return businessCustomerId == null ? null : customerService.getById(businessCustomerId);
    }

    /** The minimum chargeable weight for a shipment of this business customer: the customer's
     *  own {@code minChargeableWeightKg} when set (it replaces the company default, lower or
     *  higher), otherwise {@code CompanySettings.defaultChargeableWeightKg}. */
    private BigDecimal minimumChargeableFor(com.courier.modules.customer.domain.Customer customer) {
        BigDecimal own = customer == null ? null : customer.getMinChargeableWeightKg();
        return own != null ? own : companySettingsService.get().getDefaultChargeableWeightKg();
    }

    private BigDecimal minimumChargeableFor(UUID businessCustomerId) {
        return minimumChargeableFor(businessCustomer(businessCustomerId));
    }

    /** Sum of every item row's own {@code quantity} — the piece count a qty-level
     *  {@code Charge} (e.g. "Hamali") slab-matches and pays out on, per {@link
     *  ApplicableChargesCalculator}. Deliberately not {@code command.numberOfPackages()},
     *  a separate operator-entered box/carton count that can undercount the real piece
     *  total (e.g. one carton of 10 identical pieces booked as 1 package, 10 quantity). */
    private int totalQuantity(List<ShipmentItem> items) {
        int total = 0;
        for (ShipmentItem item : items) {
            total += item.getQuantity() == null ? 1 : item.getQuantity();
        }
        return total;
    }

    // -------------------------------------------------------------- persistence

    private void persistItems(Shipment shipment, UUID companyId, List<ShipmentItem> items) {
        for (ShipmentItem item : items) {
            item.setCompanyId(companyId);
            item.setShipmentId(shipment.getId());
            itemRepository.save(item);
        }
    }

    /** Freight for an already-booked shipment. A booking made at a manual Rate/KG (Consignment
     *  Booking with no TBB customer) may sit on a lane with no District Level Freight rate; when the
     *  rate masters cannot price it, its Rate/KG prices it again instead of refusing the edit.
     *  {@code numberOfPackages} is the shipment's stored (or edited) box count, which prices a
     *  per-box customer. */
    private FreightCalculationResult freightForBooked(UUID bookingBranchId, String deliveryPincode,
                                                      UUID destinationAreaId, BigDecimal chargeableWeight,
                                                      UUID businessCustomerId, BigDecimal declaredValue,
                                                      Integer numberOfPackages, BigDecimal ratePerKg) {
        try {
            return freightCalculationService.calculate(bookingBranchId, deliveryPincode, destinationAreaId,
                    chargeableWeight, businessCustomerId, declaredValue, numberOfPackages);
        } catch (BusinessRuleException e) {
            if (businessCustomerId != null || ratePerKg == null || ratePerKg.signum() <= 0) {
                throw e;
            }
            return freightCalculationService.calculateManual(bookingBranchId, deliveryPincode, destinationAreaId,
                    chargeableWeight, ratePerKg, numberOfPackages);
        }
    }

    /** {@code freightCalc.baseFreight()} unless the operator typed a Rate/KG (or a Freight,
     *  sent as its Rate/KG) — higher or lower than the matched slab's own rate. Per-box freight
     *  (customer or CP) is boxes x the box rate whatever Rate/KG was typed. */
    private static BigDecimal effectiveFreight(FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride) {
        if (ratePerKgOverride == null || freightCalc.rateSource().isPerBox()) {
            return freightCalc.baseFreight();
        }
        return ratePerKgOverride.multiply(freightCalc.chargeableWeight())
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private ShipmentCharge persistCharges(Shipment shipment, UUID companyId, PricingResult priced,
                                          BigDecimal otherCharges, BigDecimal odaCharge,
                                          com.courier.modules.company.domain.Branch bookingBranch,
                                          FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                          BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                          BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal invoiceValue,
                                          BigDecimal dodCodCharge, BigDecimal insuranceChargeOverride) {
        ShipmentCharge charge = toCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc,
                ratePerKgOverride, appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, invoiceValue,
                dodCodCharge, insuranceChargeOverride);
        charge.setCompanyId(companyId);
        charge.setShipmentId(shipment.getId());
        return chargeRepository.save(charge);
    }

    private void replaceCharges(Shipment shipment, UUID companyId, PricingResult priced, BigDecimal otherCharges,
                                BigDecimal odaCharge, com.courier.modules.company.domain.Branch bookingBranch,
                                FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal invoiceValue,
                                BigDecimal dodCodCharge, BigDecimal insuranceChargeOverride) {
        ShipmentCharge existing = chargeRepository
                .findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseGet(() -> {
                    ShipmentCharge fresh = ShipmentCharge.builder().build();
                    fresh.setCompanyId(companyId);
                    fresh.setShipmentId(shipment.getId());
                    return fresh;
                });
        copyCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc, ratePerKgOverride,
                appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, invoiceValue,
                dodCodCharge, insuranceChargeOverride, existing);
        chargeRepository.save(existing);
    }

    private ShipmentCharge toCharge(PricingResult priced, BigDecimal otherCharges, BigDecimal odaCharge,
                                    com.courier.modules.company.domain.Branch bookingBranch,
                                    FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                                    BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                                    BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal invoiceValue,
                                    BigDecimal dodCodCharge, BigDecimal insuranceChargeOverride) {
        ShipmentCharge charge = ShipmentCharge.builder().build();
        copyCharge(priced, otherCharges, odaCharge, bookingBranch, freightCalc, ratePerKgOverride,
                appointmentDeliveryCharge, insuranceApplicable, doorDeliveryCharge, toPayCharge, invoiceValue,
                dodCodCharge, insuranceChargeOverride, charge);
        return charge;
    }

    /** The company's To-Pay charge when {@code paymentMode} collects at delivery (To-Pay), else
     *  zero. Cash-on-delivery also collects at delivery but is the consignee's money, not a To-Pay
     *  freight collection, so it is excluded. Backend-decided — never taken from the request. */
    private BigDecimal toPayChargeFor(PaymentMode paymentMode) {
        if (!paymentMode.isCollectAtDelivery() || paymentMode.isCashOnDelivery()) {
            return BigDecimal.ZERO;
        }
        BigDecimal configured = companySettingsService.get().getToPayCharge();
        return configured == null ? BigDecimal.ZERO : configured;
    }

    /** Scale/rounding for money derived from a percentage — matches the column's own
     *  {@code DECIMAL(19,4)}. */
    private static final int MONEY_SCALE = 4;

    /** {@code insuranceApplicable}'s own rate — direct user request ("2% of Invoice Value
     *  as FOV"), independent of the Pricing Engine's rate-driven {@code
     *  InsuranceCalculator} (which this overrides when checked). */
    private static final BigDecimal INSURANCE_PERCENTAGE = BigDecimal.valueOf(2);

    /**
     * {@code otherCharges} is manual, typed at booking time — not part of the Pricing
     * Engine's own rate-driven breakup — so it is added on top of {@code priced.netAmount()}
     * rather than folded into the engine's calculation. GST on it is likewise computed here,
     * not by the Pricing Engine (which never sees {@code otherCharges} at all): at the
     * <b>booking</b> branch's own {@code gstPercentage} (V25, the same source the commission
     * percentages below already use), folded straight into the persisted {@code gstAmount} —
     * one combined GST figure, not a second line, so every report/receipt that already reads
     * {@code gstAmount} picks it up for free.
     *
     * <p>{@code freight} itself is District Level Freight's own authoritative figure
     * ({@code freightCalc.baseFreight()}), never {@code priced.freight()} — the Pricing
     * Engine is still called (see {@code priceIt}) purely for fuel/handling/insurance/
     * discount/round-off/GST%, which this integration does not change. Same delta trick as
     * {@code odaCharge} below: {@code freightDelta = freightCalc.baseFreight() -
     * priced.freight()} needs fresh GST at the booking branch's own {@code gstPercentage},
     * since {@code priced.gstAmount()} only ever taxed the engine's own (now superseded)
     * freight figure.
     *
     * <p>The commission breakdown (V28) is computed here from the <b>booking</b> branch's
     * own percentages (V25) — "use this percentage from login branch config", each branch
     * carries its own rate. The branch's commission is taken on freight <b>after</b> the
     * company's service charge is deducted, not on the original freight:
     * <ul>
     *   <li>{@code companyCommissionOnBasicFreight = freight *
     *       companyServiceChargePercentage%} — company's cut, off the original freight</li>
     *   <li>{@code remainingFreight = freight - companyCommissionOnBasicFreight}</li>
     *   <li>{@code commissionOnBasicFreight = remainingFreight *
     *       commissionOnBasicFreight%} — branch's cut, off what's left after the company's</li>
     *   <li>{@code branchCommissionOnOtherAmount = otherCharges * (100 -
     *       commissionOnOtherCharges)%} — the branch's remainder after the company's cut</li>
     *   <li>{@code totalCommission = commissionOnBasicFreight +
     *       branchCommissionOnOtherAmount} — the branch's own two lines only (V136); the
     *       company's cut stays in {@code companyCommissionOnBasicFreight}. Stored rather
     *       than re-derived on every report</li>
     * </ul>
     * The remaining freight share (after both cuts) is company/head-office revenue, not
     * stored separately.
     *
     * <p>{@code odaCharge} is an optional override of District Level Freight's own {@code
     * freightCalc.odaCharge()} — same manual-at-booking-time idea as {@code otherCharges},
     * except it replaces that line instead of adding a new one. GST is recomputed only on
     * the difference from {@code priced.odaCharge()} (the Pricing Engine's own, now-
     * superseded figure — {@code priced.gstAmount()} only ever taxed that one), at the
     * booking branch's own {@code gstPercentage} — same source {@code gstOnOtherCharges}
     * uses. An unedited ODA still nets out correctly by the same delta-algebra {@code
     * freightDelta} above relies on.
     *
     * <p>{@code appointmentDeliveryCharge} (Appointment Delivery, manual at booking time)
     * is deliberately never taxed with GST, unlike {@code otherCharges} — direct user
     * request. Added straight into {@code netAmount}, with no corresponding line folded
     * into {@code gstAmount}.
     *
     * <p>{@code insuranceApplicable} (checkbox, manual at booking time), when true,
     * replaces the Pricing Engine's own rate-driven {@code priced.insuranceCharge()} with
     * {@code invoiceValue * 2%} (FOV) instead — same delta-and-tax treatment as {@code
     * odaCharge}: only the difference from the engine's figure needs fresh GST, since
     * {@code priced.gstAmount()} only ever taxed the engine's (now possibly superseded)
     * figure. Zero when {@code invoiceValue} isn't set.
     *
     * <p>{@code doorDeliveryCharge} (Door Delivery, manual at booking time, meaningful only
     * when {@code Shipment.deliveryType} is {@code DOOR}) is taxed with GST at the booking
     * branch's own {@code gstPercentage} — same treatment as {@code otherCharges} (direct
     * user request; was previously GST-free like {@code appointmentDeliveryCharge}, which
     * stays untaxed). Callers already zero {@code doorDeliveryCharge} out for {@code OFFICE}
     * before it reaches here, so this method trusts it verbatim.
     *
     * <p>{@code toPayCharge} (the company's To-Pay charge, decided by {@link #toPayChargeFor} —
     * not typed) is taxed with GST at the booking branch's {@code gstPercentage}, same as
     * {@code doorDeliveryCharge}.
     */
    private void copyCharge(PricingResult priced, BigDecimal otherCharges, BigDecimal odaCharge,
                            com.courier.modules.company.domain.Branch bookingBranch,
                            FreightCalculationResult freightCalc, BigDecimal ratePerKgOverride,
                            BigDecimal appointmentDeliveryCharge, boolean insuranceApplicable,
                            BigDecimal doorDeliveryCharge, BigDecimal toPayCharge, BigDecimal invoiceValue,
                            BigDecimal dodCodCharge, BigDecimal insuranceChargeOverride, ShipmentCharge charge) {
        BigDecimal safeDodCodCharge = dodCodCharge == null ? BigDecimal.ZERO : dodCodCharge;
        priced = customerLevel(priced, freightCalc);
        insuranceApplicable = insuranceApplicable && !isCustomerZonePriced(freightCalc);
        BigDecimal safeOtherCharges = otherCharges == null ? BigDecimal.ZERO : otherCharges;
        BigDecimal safeAppointmentDeliveryCharge =
                appointmentDeliveryCharge == null ? BigDecimal.ZERO : appointmentDeliveryCharge;
        BigDecimal safeDoorDeliveryCharge = doorDeliveryCharge == null ? BigDecimal.ZERO : doorDeliveryCharge;
        BigDecimal safeToPayCharge = toPayCharge == null ? BigDecimal.ZERO : toPayCharge;
        BigDecimal gstOnToPayCharge = percentOf(safeToPayCharge, bookingBranch.getGstPercentage());
        BigDecimal safeInvoiceValue = invoiceValue == null ? BigDecimal.ZERO : invoiceValue;
        BigDecimal freight = effectiveFreight(freightCalc, ratePerKgOverride);
        BigDecimal freightDelta = freight.subtract(priced.freight());
        BigDecimal gstOnOtherCharges = gstOnOtherCharges(safeOtherCharges, bookingBranch);
        BigDecimal gstOnDoorDeliveryCharge = percentOf(safeDoorDeliveryCharge, bookingBranch.getGstPercentage());
        BigDecimal gstOnFreightDelta = percentOf(freightDelta, bookingBranch.getGstPercentage());

        BigDecimal finalOdaCharge = odaCharge == null ? freightCalc.odaCharge() : odaCharge;
        BigDecimal odaChargeDelta = finalOdaCharge.subtract(priced.odaCharge());
        BigDecimal gstOnOdaChargeDelta = percentOf(odaChargeDelta, bookingBranch.getGstPercentage());

        // A typed FOV wins over the checkbox's 2% and the engine's own figure, higher or lower.
        BigDecimal finalInsuranceCharge = insuranceChargeOverride != null && !isCustomerZonePriced(freightCalc)
                ? insuranceChargeOverride
                : insuranceApplicable ? percentOf(safeInvoiceValue, INSURANCE_PERCENTAGE) : priced.insuranceCharge();
        BigDecimal insuranceChargeDelta = finalInsuranceCharge.subtract(priced.insuranceCharge());
        BigDecimal gstOnInsuranceChargeDelta = percentOf(insuranceChargeDelta, bookingBranch.getGstPercentage());

        BigDecimal branchShareOfOtherCharges = BigDecimal.valueOf(100)
                .subtract(bookingBranch.getCommissionOnOtherCharges());
        BigDecimal companyCommissionOnBasicFreight =
                percentOf(freight, bookingBranch.getCompanyServiceChargePercentage());
        BigDecimal remainingFreight = freight.subtract(companyCommissionOnBasicFreight);
        BigDecimal commissionOnBasicFreight =
                percentOf(remainingFreight, bookingBranch.getCommissionOnBasicFreight());
        BigDecimal branchCommissionOnOtherAmount = percentOf(safeOtherCharges, branchShareOfOtherCharges);
        BigDecimal totalCommission = commissionOnBasicFreight
                .add(branchCommissionOnOtherAmount);

        charge.setFreight(freight);
        charge.setFuelCharge(priced.fuelCharge());
        charge.setHandlingCharge(priced.handlingCharge());
        charge.setOdaCharge(finalOdaCharge);
        charge.setInsuranceCharge(finalInsuranceCharge);
        charge.setApplicableCharges(priced.applicableCharges());
        charge.setGstAmount(priced.gstAmount().add(gstOnOtherCharges).add(gstOnOdaChargeDelta).add(gstOnFreightDelta)
                .add(gstOnInsuranceChargeDelta).add(gstOnDoorDeliveryCharge).add(gstOnToPayCharge));
        charge.setDiscountAmount(priced.discountAmount());
        // Other Charges/ODA/Door Delivery/Freight/Insurance deltas are added after the
        // Pricing Engine already rounded its own totalBeforeRoundOff — re-round the full
        // total here rather than reusing priced.roundOff(), or the persisted Net Amount
        // drifts off the company's round-off rule (e.g. no longer a multiple of 5).
        BigDecimal totalBeforeRoundOff = priced.netAmount().subtract(priced.roundOff())
                .add(safeOtherCharges).add(gstOnOtherCharges)
                .add(odaChargeDelta).add(gstOnOdaChargeDelta).add(freightDelta).add(gstOnFreightDelta)
                .add(safeAppointmentDeliveryCharge).add(safeDoorDeliveryCharge).add(gstOnDoorDeliveryCharge)
                .add(insuranceChargeDelta).add(gstOnInsuranceChargeDelta)
                .add(safeToPayCharge).add(gstOnToPayCharge)
                .add(dodCodCharge == null ? BigDecimal.ZERO : dodCodCharge);
        BigDecimal roundedNetAmount = roundOffRule().apply(totalBeforeRoundOff);
        charge.setRoundOff(roundedNetAmount.subtract(totalBeforeRoundOff));
        charge.setOtherCharges(safeOtherCharges);
        charge.setAppointmentDeliveryCharge(safeAppointmentDeliveryCharge);
        charge.setDoorDeliveryCharge(safeDoorDeliveryCharge);
        charge.setToPayCharge(safeToPayCharge);
        charge.setDodCodCharge(safeDodCodCharge);
        charge.setCommissionOnBasicFreight(commissionOnBasicFreight);
        charge.setBranchCommissionOnOtherAmount(branchCommissionOnOtherAmount);
        charge.setCompanyCommissionOnBasicFreight(companyCommissionOnBasicFreight);
        charge.setTotalCommission(totalCommission);
        charge.setNetAmount(roundedNetAmount);
        charge.setMatchedRouteId(priced.matchedRoute() == null ? null : priced.matchedRoute().getId());
        charge.setMatchedRateId(priced.matchedRate() == null ? null : priced.matchedRate().getId());
        charge.setAppliedFreightFactor(priced.appliedFreightFactor());
        // Never kept for a per-box charge: it was ignored, and would reprice the shipment if
        // the customer later went back to per kg.
        charge.setRatePerKgOverride(
                freightCalc.rateSource().isPerBox() ? null : ratePerKgOverride);
    }

    /** A TBB (credit) payment mode — billed to the customer's account, or coded TBB. Same rule as
     *  {@code PaymentModeRepository.findTbbModeIds}. */
    static boolean isTbb(PaymentMode mode) {
        return PaymentMode.isTbb(mode);
    }

    /** The Pricing Engine's result with every amount zero (weights and matches kept): a "Rate Not
     *  Setup" booking charges nothing rate-driven until its customer's rate is added. */
    static PricingResult unpricedEngineResult(PricingResult priced) {
        BigDecimal zero = BigDecimal.ZERO;
        return new PricingResult(priced.matchedRoute(), priced.matchedRate(), priced.actualWeight(),
                priced.volumetricWeight(), priced.chargeableWeight(), zero, zero, zero, zero, zero, zero,
                List.of(), zero, zero, zero, zero, null);
    }

    /** True when a TBB Customer's own pricing zone priced this booking (not District Level
     *  Freight or a typed manual rate). */
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static boolean isCustomerZonePriced(FreightCalculationResult freightCalc) {
        return freightCalc != null && freightCalc.customerZoneName() != null;
    }

    /**
     * A TBB Customer booking is charged at the customer's own level: freight from the
     * customer's zone rate and the non-freight lines from the same rate card (docket, mathadi,
     * pack, fuel %, FOV %), which ride as Other Charges. The Pricing Engine's general lines —
     * Fuel, Handling, Insurance and the Charges-master "applicable charges" — would charge the
     * customer a second time for the same things, so they are taken out here, with the GST
     * the engine had put on them (at the engine's own effective rate). Freight, ODA, discount
     * and round-off are left as they were; the caller re-rounds the final total anyway.
     * Any other booking is returned unchanged.
     */
    static PricingResult customerLevel(PricingResult priced, FreightCalculationResult freightCalc) {
        if (!isCustomerZonePriced(freightCalc)) {
            return priced;
        }
        BigDecimal removed = priced.fuelCharge().add(priced.handlingCharge())
                .add(priced.insuranceCharge()).add(priced.applicableCharges());
        if (removed.signum() == 0) {
            return priced;
        }
        BigDecimal subtotal = priced.freight().add(priced.odaCharge()).add(removed);
        BigDecimal gstRemoved = subtotal.signum() == 0 ? BigDecimal.ZERO
                : removed.multiply(priced.gstAmount()).divide(subtotal, 2, java.math.RoundingMode.HALF_UP);
        return new PricingResult(priced.matchedRoute(), priced.matchedRate(), priced.actualWeight(),
                priced.volumetricWeight(), priced.chargeableWeight(), priced.freight(),
                BigDecimal.ZERO, BigDecimal.ZERO, priced.odaCharge(), BigDecimal.ZERO,
                BigDecimal.ZERO, List.of(),
                priced.gstAmount().subtract(gstRemoved), priced.discountAmount(), priced.roundOff(),
                priced.netAmount().subtract(removed).subtract(gstRemoved), priced.appliedFreightFactor());
    }

    private static BigDecimal percentOf(BigDecimal amount, BigDecimal percentage) {
        return amount.multiply(percentage)
                .divide(BigDecimal.valueOf(100), MONEY_SCALE, java.math.RoundingMode.HALF_UP);
    }

    private static BigDecimal gstOnOtherCharges(BigDecimal otherCharges,
                                                com.courier.modules.company.domain.Branch bookingBranch) {
        return percentOf(otherCharges, bookingBranch.getGstPercentage());
    }

    /** Same total {@link #copyCharge} persists as {@code netAmount} — used ahead of that
     *  call too, for the pre-booking wallet-sufficiency check and audit logging, so both
     *  never drift apart. Re-rounds per the company's {@link #roundOffRule()} the same way
     *  {@link #copyCharge} does, rather than reusing {@code priced.roundOff()}. */
    private BigDecimal netAmountWithOtherCharges(PricingResult priced, BigDecimal otherCharges,
                                                  BigDecimal odaCharge,
                                                  com.courier.modules.company.domain.Branch bookingBranch,
                                                  FreightCalculationResult freightCalc,
                                                  BigDecimal ratePerKgOverride,
                                                  BigDecimal appointmentDeliveryCharge,
                                                  boolean insuranceApplicable,
                                                  BigDecimal doorDeliveryCharge,
                                                  BigDecimal toPayCharge,
                                                  BigDecimal invoiceValue,
                                                  BigDecimal dodCodCharge,
                                                  BigDecimal insuranceChargeOverride) {
        priced = customerLevel(priced, freightCalc);
        insuranceApplicable = insuranceApplicable && !isCustomerZonePriced(freightCalc);
        BigDecimal safeOtherCharges = otherCharges == null ? BigDecimal.ZERO : otherCharges;
        BigDecimal safeAppointmentDeliveryCharge =
                appointmentDeliveryCharge == null ? BigDecimal.ZERO : appointmentDeliveryCharge;
        BigDecimal safeDoorDeliveryCharge = doorDeliveryCharge == null ? BigDecimal.ZERO : doorDeliveryCharge;
        BigDecimal safeToPayCharge = toPayCharge == null ? BigDecimal.ZERO : toPayCharge;
        BigDecimal gstOnToPayCharge = percentOf(safeToPayCharge, bookingBranch.getGstPercentage());
        BigDecimal safeInvoiceValue = invoiceValue == null ? BigDecimal.ZERO : invoiceValue;
        BigDecimal gstOnDoorDeliveryCharge = percentOf(safeDoorDeliveryCharge, bookingBranch.getGstPercentage());
        BigDecimal freight = effectiveFreight(freightCalc, ratePerKgOverride);
        BigDecimal freightDelta = freight.subtract(priced.freight());
        BigDecimal gstOnFreightDelta = percentOf(freightDelta, bookingBranch.getGstPercentage());
        BigDecimal finalOdaCharge = odaCharge == null ? freightCalc.odaCharge() : odaCharge;
        BigDecimal odaChargeDelta = finalOdaCharge.subtract(priced.odaCharge());
        BigDecimal gstOnOdaChargeDelta = percentOf(odaChargeDelta, bookingBranch.getGstPercentage());
        // A typed FOV wins over the checkbox's 2% and the engine's own figure, higher or lower.
        BigDecimal finalInsuranceCharge = insuranceChargeOverride != null && !isCustomerZonePriced(freightCalc)
                ? insuranceChargeOverride
                : insuranceApplicable ? percentOf(safeInvoiceValue, INSURANCE_PERCENTAGE) : priced.insuranceCharge();
        BigDecimal insuranceChargeDelta = finalInsuranceCharge.subtract(priced.insuranceCharge());
        BigDecimal gstOnInsuranceChargeDelta = percentOf(insuranceChargeDelta, bookingBranch.getGstPercentage());
        BigDecimal totalBeforeRoundOff = priced.netAmount().subtract(priced.roundOff())
                .add(safeOtherCharges).add(gstOnOtherCharges(safeOtherCharges, bookingBranch))
                .add(odaChargeDelta).add(gstOnOdaChargeDelta).add(freightDelta).add(gstOnFreightDelta)
                .add(safeAppointmentDeliveryCharge).add(safeDoorDeliveryCharge).add(gstOnDoorDeliveryCharge)
                .add(insuranceChargeDelta).add(gstOnInsuranceChargeDelta)
                .add(safeToPayCharge).add(gstOnToPayCharge)
                .add(dodCodCharge == null ? BigDecimal.ZERO : dodCodCharge);
        return roundOffRule().apply(totalBeforeRoundOff);
    }

    /** The company's configured {@link RoundingRule} for Shipment Booking's final Net
     *  Amount — see {@code CompanySettings.roundOffRule}. Same resolution (and same blank/
     *  since-renamed-value fallback to {@link PricingProperties#getRoundingRule()}) as
     *  {@code PricingEngineImpl.resolveRoundingRule}, so the two never disagree. */
    private RoundingRule roundOffRule() {
        String stored = companySettingsService.get().getRoundOffRule();
        if (stored == null || stored.isBlank()) {
            return pricingProperties.getRoundingRule();
        }
        try {
            return RoundingRule.valueOf(stored);
        } catch (IllegalArgumentException invalid) {
            return pricingProperties.getRoundingRule();
        }
    }

    private void appendHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                               ShipmentStatus status, String remarks) {
        appendHistory(shipment, companyId, previous, status, remarks, null, null, null);
    }

    /**
     * @param branchId   which branch this transition happened at — null for BOOKED/CANCELLED
     * @param manifestId which manifest this transition belongs to — set from MANIFEST_CREATED onward
     * @param vehicleId  which vehicle carried it — set only on the DISPATCHED entry
     */
    private void appendHistory(Shipment shipment, UUID companyId, ShipmentStatus previous,
                               ShipmentStatus status, String remarks, UUID branchId, UUID manifestId,
                               UUID vehicleId) {
        ShipmentStatusHistory entry = ShipmentStatusHistory.builder()
                .shipmentId(shipment.getId())
                .branchId(branchId)
                .manifestId(manifestId)
                .vehicleId(vehicleId)
                .status(status)
                .previousStatus(previous)
                .remarks(remarks)
                .changedBy(SecurityUtils.getCurrentUserId().orElse(null))
                .changedAt(Instant.now())
                .build();
        entry.setCompanyId(companyId);
        historyRepository.save(entry);

        Map<String, Object> oldStatus = new java.util.LinkedHashMap<>();
        oldStatus.put("status", previous == null ? null : previous.name());
        Map<String, Object> newStatus = new java.util.LinkedHashMap<>();
        newStatus.put("status", status.name());
        newStatus.put("remarks", remarks);
        newStatus.put("branchId", branchId);
        newStatus.put("manifestId", manifestId);
        newStatus.put("vehicleId", vehicleId);
        trail(EntityActivityRecorder.SHIPMENT, shipment.getId(), "STATUS_" + status.name(),
                "Shipment " + shipment.getShipmentNumber() + " " + status.name().replace('_', ' ').toLowerCase()
                        + (remarks == null || remarks.isBlank() ? "" : " — " + remarks), oldStatus, newStatus);
        if (manifestId != null) {
            trail(EntityActivityRecorder.MANIFEST, manifestId, "SHIPMENT_" + status.name(),
                    "Shipment " + shipment.getShipmentNumber() + " " + status.name().replace('_', ' ').toLowerCase(),
                    oldStatus, Map.of("shipmentNumber", shipment.getShipmentNumber(), "status", status.name()));
        }
    }

    /**
     * Informational only — which lane priced this shipment, for a support desk reading
     * the charge breakup later. Resolved fresh rather than stored, so a route renamed
     * after booking still shows its current code; a route deleted since simply shows
     * none, since {@code matchedRouteId} carries no physical FK (see the migration).
     */
    private String resolveRouteCode(ShipmentCharge charge) {
        if (charge.getMatchedRouteId() == null) {
            return null;
        }
        Route route = tryResolve(() -> routeService.getById(charge.getMatchedRouteId()));
        return route == null ? null : route.getCode();
    }

    private String resolveRateCode(ShipmentCharge charge) {
        if (charge.getMatchedRateId() == null) {
            return null;
        }
        Rate rate = tryResolve(() -> rateService.getById(charge.getMatchedRateId()));
        return rate == null ? null : rate.getRateCode();
    }

    private <T> T tryResolve(java.util.function.Supplier<T> supplier) {
        try {
            return supplier.get();
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ helpers

    private Shipment loadOrThrow(UUID id, UUID companyId) {
        return shipmentRepository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    /** Frees an auto-generated number ({@code "<BRANCH_CODE>-<6 digits>"} of the booking
     *  branch) for the branch's next booking and renames the cancelled row to
     *  {@code "<number>-CXL"}. Manually typed numbers are left alone. */
    private void releaseShipmentNumber(Shipment shipment) {
        String number = shipment.getShipmentNumber();
        if (shipment.getBookingBranchId() == null || number.length() + 6 > 30) {
            return;
        }
        String branchCode = bookingBranchOf(shipment).getBranchCode();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^" + java.util.regex.Pattern.quote(branchCode) + "-(\\d{6})$").matcher(number);
        if (!m.matches()) {
            return;
        }
        // A freed serial gets re-issued and may be cancelled again, so "-CXL" can already be
        // taken (uk_shipments_company_number): pick the first free suffix.
        String renamed = number + "-CXL";
        byte[] companyBytes = TimeOrderedUuid.toBytes(shipment.getCompanyId());
        for (int n = 2; shipmentRepository.countNumberRaw(companyBytes, renamed) > 0 && n < 100; n++) {
            renamed = number + "-CXL" + n;
        }
        log.info("Releasing shipment number {} as {}", number, renamed);
        shipmentRepository.renameShipmentNumber(TimeOrderedUuid.toBytes(shipment.getId()), renamed);
        releasedShipmentNumberRepository.release(
                TimeOrderedUuid.toBytes(shipment.getBookingBranchId()), Long.parseLong(m.group(1)));
    }

    /**
     * {@code "<BRANCH_CODE>-<6-digit serial>"} — a per-branch counter, not a random
     * candidate: {@link BranchShipmentSequenceRepository#advance} takes the row's own
     * lock, so no existence-check-and-retry is needed, the same as {@link
     * #nextTrackingNumber}.
     */
    private String nextShipmentNumber(UUID companyId, UUID bookingBranchId, String branchCode) {
        byte[] branchIdBytes = TimeOrderedUuid.toBytes(bookingBranchId);
        byte[] companyBytes = TimeOrderedUuid.toBytes(companyId);
        // A cancelled shipment's number is handed out again before the counter moves. A pooled
        // serial whose number is already in use (the pool row outlived a re-issue) is dropped,
        // not returned: handing it out would hit uk_shipments_company_number, roll the booking
        // back, and put the row back in the pool, failing every later booking of the branch.
        for (int i = 0; i < 100; i++) {
            java.util.Optional<Long> released = releasedShipmentNumberRepository.take(branchIdBytes);
            if (released.isEmpty()) {
                break;
            }
            String candidate = "%s-%06d".formatted(branchCode, released.get());
            if (shipmentRepository.countNumberRaw(companyBytes, candidate) == 0) {
                return candidate;
            }
            log.warn("Dropping stale released shipment number {}: already in use", candidate);
        }
        branchShipmentSequenceRepository.advance(branchIdBytes);
        long serial = branchShipmentSequenceRepository.nextValue();
        return "%s-%06d".formatted(branchCode, serial);
    }

    /**
     * {@code "<YYMM><7-digit serial>"}, 11 digits total (e.g. {@code 260800000001}) — a
     * company-wide counter (every branch of a company shares one series), on direct
     * request replacing the old dated-random AWB format. Same collision-free counter
     * contract as {@link #nextShipmentNumber}.
     */
    private String nextTrackingNumber(UUID companyId) {
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        companyShipmentSequenceRepository.advance(companyIdBytes);
        long serial = companyShipmentSequenceRepository.nextValue();
        String yearMonth = YEAR_MONTH.format(Instant.now());
        return "%s%07d".formatted(yearMonth, serial);
    }

    /**
     * {@code "DRS" + 6-digit serial}, e.g. {@code DRS000001} — a company-wide counter, one
     * value per bulk {@link #assignOutForDelivery} call. Same collision-free counter
     * contract as {@link #nextShipmentNumber}/{@link #nextTrackingNumber}.
     */
    private String nextDrsNumber(UUID companyId) {
        byte[] companyIdBytes = TimeOrderedUuid.toBytes(companyId);
        companyDrsSequenceRepository.advance(companyIdBytes);
        long serial = companyDrsSequenceRepository.nextValue();
        return "DRS%06d".formatted(serial);
    }

    private void requireCurrentVersion(Shipment shipment, Long expectedVersion) {
        if (expectedVersion == null) {
            return;
        }
        if (!Objects.equals(shipment.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Shipment.class, shipment.getId());
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Shipments belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUser()
                .map(user -> user.email() == null ? user.userId().toString() : user.email())
                .orElse("system");
    }
}
