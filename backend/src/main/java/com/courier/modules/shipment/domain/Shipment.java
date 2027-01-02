package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The aggregate root of Shipment Booking: one row per booked shipment.
 *
 * <p>Sender/receiver are plain text on this row — name, address and contact number typed
 * at booking time, not a reference into the Customer module (no {@code Customer}/{@code
 * CustomerAddress} lookup at all here; the LR is printed from whatever the booking desk
 * typed). {@code pickupPincode}/{@code deliveryPincode} are typed alongside them and feed
 * the Pricing Engine directly — there is no address record left to resolve a pincode id
 * from.
 *
 * <p>{@code actualWeight}/{@code volumetricWeight}/{@code chargeableWeight} are computed
 * once at booking time from the item grid, using the Pricing Engine's own reusable
 * {@link com.courier.modules.pricing.domain.WeightCalculator}/{@link
 * com.courier.modules.pricing.domain.VolumetricCalculator}/{@link
 * com.courier.modules.pricing.domain.ChargeableWeightCalculator} — this module never
 * reimplements that arithmetic, only calls it once per item and sums the result. See
 * {@code ShipmentServiceImpl} and {@code MEMORY/modules/shipment-booking.md}.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "shipments",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_shipments_company_number",
                        columnNames = {"company_id", "shipment_number"}),
                @UniqueConstraint(name = "uk_shipments_company_tracking",
                        columnNames = {"company_id", "tracking_number"})
        },
        indexes = {
                @Index(name = "idx_shipments_tracking", columnList = "tracking_number"),
                @Index(name = "idx_shipments_status", columnList = "company_id, status, created_at"),
                @Index(name = "idx_shipments_booking_branch",
                        columnList = "company_id, booking_branch_id, status"),
                @Index(name = "idx_shipments_delivery_branch",
                        columnList = "company_id, delivery_branch_id, status")
        })
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class Shipment extends CompanyOwnedEntity {

    @Column(name = "shipment_number", nullable = false, updatable = false, length = 30)
    private String shipmentNumber;

    @Column(name = "tracking_number", nullable = false, updatable = false, length = 30)
    private String trackingNumber;

    @Column(name = "booking_date", nullable = false)
    private LocalDate bookingDate;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "booking_branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID bookingBranchId;

    /**
     * Always null at booking — the operator only picks a destination pincode/area, never
     * a Delivery Branch, and {@code ShipmentServiceImpl.create}/{@code update} resolve one
     * off {@code branch_pincode_mapping} only to price the booking, never to persist it
     * here. Filled in for real, once, the first time a Manifest Creation (Manifest) is created
     * for this shipment's {@code toCity} — see {@code ShipmentServiceImpl.attachToManifest}.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "delivery_branch_id", columnDefinition = "BINARY(16)")
    private UUID deliveryBranchId;

    /** The booking branch's own city — plain text, same modelling as {@code Branch.city},
     *  shown at booking instead of a branch picker. */
    @Column(name = "from_city", length = 120)
    private String fromCity;

    /** The destination pincode/area's resolved city — plain text, shown at booking
     *  instead of a Delivery Branch picker. */
    @Column(name = "to_city", length = 120)
    private String toCity;

    /**
     * The manifest this shipment is currently scanned onto — set by Shipment Movement's
     * manifest creation, cleared by nothing (a delivered/returned/cancelled shipment
     * keeps its last manifest for history). No physical FK: manifest is a different
     * module, validated in {@code ShipmentMovementServiceImpl}.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "manifest_id", columnDefinition = "BINARY(16)")
    private UUID manifestId;

    /**
     * Where this shipment physically is right now — the booking branch at booking time,
     * updated by later movement steps. No physical FK: branch is a different module.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "current_location_id", columnDefinition = "BINARY(16)")
    private UUID currentLocationId;

    /**
     * Where this shipment is headed next — the crossing branch when one was picked at
     * booking time, otherwise null until a Manifest Creation assigns a real delivery branch (set
     * to the same value as {@code deliveryBranchId} from that point on). No physical FK.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "next_location_id", columnDefinition = "BINARY(16)")
    private UUID nextLocationId;

    /** The manifest that gave this shipment its next stop and delivery branch, so taking it off that
     *  manifest can undo them. Null when the stop was there before (a crossing hop). */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "routed_by_manifest_id", columnDefinition = "BINARY(16)")
    private UUID routedByManifestId;

    @Column(name = "pickup_pincode", nullable = false, length = 10)
    private String pickupPincode;

    @Column(name = "delivery_pincode", nullable = false, length = 10)
    private String deliveryPincode;

    /** The specific Area of {@code deliveryPincode} the operator picked at booking, when
     *  that pincode has more than one — null for older shipments booked before this
     *  column existed. Lets the printed receipt show the area actually chosen instead of
     *  the pincode's single fixed "primary" area. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "destination_area_id", columnDefinition = "BINARY(16)")
    private UUID destinationAreaId;

    /** The TBB Customer this booking was made for, when it was booked through
     *  "TBB Customer booking" — freight is priced from that customer's pricing-zone
     *  rate card when one covers the destination, and re-derived from it on edit. Null for
     *  every ordinary booking and for shipments booked before this column existed. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "business_customer_id", columnDefinition = "BINARY(16)")
    private UUID businessCustomerId;

    @Column(name = "sender_name", nullable = false, length = 150)
    private String senderName;

    @Column(name = "sender_address", nullable = false, length = 500)
    private String senderAddress;

    @Column(name = "sender_contact", nullable = false, length = 20)
    private String senderContact;

    /** Consignor (sender)'s GSTIN; null = unregistered or not given. Checked with the GSTN checksum at booking. */
    @Column(name = "sender_gstin", length = 15)
    private String senderGstin;

    /** Consignor (sender)'s legal / trade name as on its GST registration, where it differs from the name above. */
    @Column(name = "sender_trade_name", length = 150)
    private String senderTradeName;

    @Column(name = "sender_place", length = 100)
    private String senderPlace;

    /** Two-digit GST state code, from the GSTIN or else the pincode's state master. */
    @Column(name = "sender_state_code", length = 2)
    private String senderStateCode;

    @Column(name = "receiver_name", nullable = false, length = 150)
    private String receiverName;

    @Column(name = "receiver_address", nullable = false, length = 500)
    private String receiverAddress;

    @Column(name = "receiver_contact", nullable = false, length = 20)
    private String receiverContact;

    /** Consignee (receiver)'s GSTIN; null = unregistered or not given. Checked with the GSTN checksum at booking. */
    @Column(name = "receiver_gstin", length = 15)
    private String receiverGstin;

    /** Consignee (receiver)'s legal / trade name as on its GST registration, where it differs from the name above. */
    @Column(name = "receiver_trade_name", length = 150)
    private String receiverTradeName;

    @Column(name = "receiver_place", length = 100)
    private String receiverPlace;

    /** Two-digit GST state code, from the GSTIN or else the pincode's state master. */
    @Column(name = "receiver_state_code", length = 2)
    private String receiverStateCode;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "service_type_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID serviceTypeId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "package_type_id", columnDefinition = "BINARY(16)")
    private UUID packageTypeId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "payment_mode_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID paymentModeId;

    /** Set when a company admin flipped this still-BOOKED shipment between PAID and TO_PAY:
     *  the mode it had before the (latest) change. Null means "never changed". */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "payment_mode_changed_from_id", columnDefinition = "BINARY(16)")
    private UUID paymentModeChangedFromId;

    @Column(name = "payment_mode_changed_at")
    private Instant paymentModeChangedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "payment_mode_changed_by", columnDefinition = "BINARY(16)")
    private UUID paymentModeChangedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "shipment_type", nullable = false, length = 20)
    @Builder.Default
    private ShipmentType shipmentType = ShipmentType.NON_DOCUMENT;

    @Column(name = "expected_delivery_date")
    private LocalDate expectedDeliveryDate;

    @Column(name = "actual_weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal actualWeight;

    @Column(name = "volumetric_weight", nullable = false, precision = 12, scale = 3)
    @Builder.Default
    private BigDecimal volumetricWeight = BigDecimal.ZERO;

    @Column(name = "chargeable_weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal chargeableWeight;

    @Column(name = "declared_value", precision = 19, scale = 4)
    private BigDecimal declaredValue;

    /** Entered at booking time — the number {@code EwayBillService.isRequired} checks
     *  against the company's own configurable threshold. Distinct from {@link #declaredValue}
     *  (an insurance-adjacent figure the Pricing Engine reads); this one drives only the
     *  E-Way Bill mandatory/optional decision. See {@code com.courier.modules.ewaybill}. */
    @Column(name = "invoice_value", precision = 19, scale = 4)
    private BigDecimal invoiceValue;

    /** Frozen at booking time from {@link #invoiceValue} vs. the threshold in effect that
     *  moment — never recomputed against a later threshold change, so an already-booked
     *  shipment's own requirement never silently drifts. */
    @Column(name = "eway_bill_required", nullable = false)
    @Builder.Default
    private boolean ewayBillRequired = false;

    @Column(name = "number_of_packages", nullable = false)
    @Builder.Default
    private Integer numberOfPackages = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private ShipmentStatus status = ShipmentStatus.BOOKED;

    /** Set once this shipment's POD verification reaches {@code PASS} — by AI auto-pass, a
     *  manual reviewer's approve, or a company-direct upload (always auto-approved). Delivery
     *  commission (DRS charge, weight commission, TO_PAY/COD booking commission) waits for
     *  this, not just for {@code DELIVERED} — see {@code ShipmentServiceImpl
     *  .creditDeliveryCommissionsIfEligible} and {@code PodVerificationServiceImpl}. */
    @Column(name = "pod_approved", nullable = false)
    @Builder.Default
    private boolean podApproved = false;

    /** Guards {@link #podApproved}-gated commission crediting against firing twice — POD
     *  approval and delivery can happen in either order, and both call sites check this. */
    @Column(name = "commission_credited", nullable = false)
    @Builder.Default
    private boolean commissionCredited = false;

    /** When the booking branch's commission was credited to its wallet — first in-scan at a hub
     *  or final delivery branch (collect-at-booking), or delivery (TO_PAY/COD). Null = pending. */
    @Column(name = "booking_commission_credited_at")
    private java.time.Instant bookingCommissionCreditedAt;

    @Column(name = "booking_commission_credited_amount", precision = 19, scale = 2)
    private java.math.BigDecimal bookingCommissionCreditedAmount;

    @Column(name = "remarks", length = 500)
    private String remarks;

    /** The consignor's invoice number, typed at booking (Invoice &amp; Instructions). */
    @Column(name = "invoice_number", length = 500)
    private String invoiceNumber;

    /** DOD note — free text typed at booking, as on the old Consignment screen. */
    @Column(name = "dod_text", length = 500)
    private String dodText;

    /** COD note — free text typed at booking, as on the old Consignment screen. */
    @Column(name = "cod_text", length = 500)
    private String codText;

    /** Optional at booking time — when true, {@link #appointmentDate}/{@link
     *  #appointmentTimeSlot} must be set and the operator may charge an Appointment
     *  Delivery Charge ({@code ShipmentCharge.appointmentDeliveryCharge}, deliberately
     *  GST-free — see that field). */
    @Column(name = "appointment_delivery", nullable = false)
    @Builder.Default
    private boolean appointmentDelivery = false;

    @Column(name = "appointment_date")
    private LocalDate appointmentDate;

    /** Free text, e.g. {@code "1:00-2:00"} — not a structured time range. */
    @Column(name = "appointment_time_slot", length = 20)
    private String appointmentTimeSlot;

    /** Optional at booking time — when true, insurance is charged at 2% of freight
     *  instead of the Pricing Engine's own rate-driven insurance figure. See
     *  {@code ShipmentServiceImpl.copyCharge}. */
    @Column(name = "insurance_applicable", nullable = false)
    @Builder.Default
    private boolean insuranceApplicable = false;

    /** {@code DOOR} (default) may carry a manual, GST-free {@code
     *  ShipmentCharge.doorDeliveryCharge}; {@code OFFICE} never charges extra —
     *  enforced server-side in {@code ShipmentServiceImpl.copyCharge}, not just UX. */
    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_type", nullable = false, length = 10)
    @Builder.Default
    private DeliveryType deliveryType = DeliveryType.DOOR;

    /** {@link FlowType#STANDARD} for every shipment before {@code V104}; {@link FlowType#MSRTC}
     *  shipments carry a delivery branch from booking and only join MSRTC manifests. */
    @Enumerated(EnumType.STRING)
    @Column(name = "flow_type", nullable = false, length = 20, updatable = false)
    @Builder.Default
    private FlowType flowType = FlowType.STANDARD;

    /** True for a shipment brought in from the old software's export — history only: no
     *  pricing, wallet, commission or notification ever ran for it. See
     *  {@code com.courier.modules.legacyimport}. */
    @Column(name = "legacy_import", nullable = false, updatable = false)
    @Builder.Default
    private boolean legacyImport = false;

    /** The import batch that created this shipment; null for every ordinary booking. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "legacy_batch_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID legacyBatchId;

    /** "Rate Not Setup" (V209): a TBB booking whose customer had no rate for the lane, booked at
     *  zero charges. Cleared by the server once the customer's rate is added and the shipment
     *  is priced. Never set from a client flag — see {@code ShipmentServiceImpl.quote}. */
    @Column(name = "rate_not_set", nullable = false)
    @Builder.Default
    private boolean rateNotSet = false;

    /** When it was booked without a rate; null once priced (or never pending). */
    @Column(name = "rate_not_set_since")
    private Instant rateNotSetSince;

    /** Where it was booked (V211). {@code CUSTOMER}: still at the customer until the hub receives it.
     *  Every branch that is not a hub books as {@code HUB}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "booked_at", nullable = false, length = 10)
    @Builder.Default
    private BookedAt bookedAt = BookedAt.HUB;

    /** When the hub scanned in a Booked-at-Customer shipment; null until then, and always for {@code HUB}. */
    @Column(name = "pickup_received_at")
    private Instant pickupReceivedAt;

    /**
     * The hub that booked this shipment on behalf of {@link #bookingBranchId} ("Book on behalf of").
     * The booking branch pays, prices and earns as if it had booked it; the parcel itself starts at
     * this hub. Null for an ordinary booking.
     */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "booked_by_branch_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID bookedByBranchId;

    // ---------------------------------------------------------------- behaviour

    /** Where the parcel was physically booked: the hub for an on-behalf booking, else the booking branch. */
    public UUID originBranchId() {
        return bookedByBranchId != null ? bookedByBranchId : bookingBranchId;
    }

    /** Booked at the customer's premises and not yet received at the hub. */
    public boolean isAwaitingPickup() {
        return bookedAt == BookedAt.CUSTOMER && pickupReceivedAt == null;
    }

    public void markPickupReceived(Instant at) {
        this.pickupReceivedAt = at;
    }

    public boolean isEditable() {
        return status == ShipmentStatus.BOOKED;
    }

    /**
     * @throws BusinessRuleException the requested transition is not legal from the current
     *         status — {@code ShipmentStatus.canTransitionTo} is the single source of truth
     */
    public void transitionTo(ShipmentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new BusinessRuleException(
                    "Shipment %s cannot move from %s to %s.".formatted(shipmentNumber, status, next));
        }
        this.status = next;
    }

    /**
     * Writes {@code next} with no adjacency check at all — {@code ShipmentServiceImpl
     * .overrideStatus}'s raw fallback for a manual-override jump that isn't a legal
     * {@link ShipmentStatus#canTransitionTo} edge (or has no real service method covering it).
     * Refuses only a terminal current status (DELIVERED/RETURNED/CANCELLED) — those are
     * final by design, not a state a company setting should be able to reopen.
     */
    public void forceStatus(ShipmentStatus next) {
        if (status.isTerminal()) {
            throw new BusinessRuleException(
                    "Shipment %s is %s, a final status — it cannot be overridden any further."
                            .formatted(shipmentNumber, status));
        }
        if (next == null) {
            throw new BusinessRuleException("A target status is required.");
        }
        this.status = next;
    }

    public void applyInvariants() {
        this.remarks = blankToNull(remarks);
        if (bookingBranchId == null) {
            throw new BusinessRuleException("A shipment needs a booking branch.");
        }
        this.senderName = blankToNull(senderName);
        this.senderAddress = blankToNull(senderAddress);
        this.senderContact = blankToNull(senderContact);
        this.receiverName = blankToNull(receiverName);
        this.receiverAddress = blankToNull(receiverAddress);
        this.receiverContact = blankToNull(receiverContact);
        this.senderGstin = com.courier.shared.gst.Gstin.normalize(senderGstin);
        this.receiverGstin = com.courier.shared.gst.Gstin.normalize(receiverGstin);
        this.senderTradeName = blankToNull(senderTradeName);
        this.receiverTradeName = blankToNull(receiverTradeName);
        this.senderPlace = blankToNull(senderPlace);
        this.receiverPlace = blankToNull(receiverPlace);
        if (senderGstin != null && !com.courier.shared.gst.Gstin.isValid(senderGstin)) {
            throw new BusinessRuleException("Consignor GSTIN " + senderGstin + " is not a valid GSTIN.");
        }
        if (receiverGstin != null && !com.courier.shared.gst.Gstin.isValid(receiverGstin)) {
            throw new BusinessRuleException("Consignee GSTIN " + receiverGstin + " is not a valid GSTIN.");
        }
        if (senderName == null || senderAddress == null || senderContact == null) {
            throw new BusinessRuleException("A shipment needs sender name, address and contact number.");
        }
        if (receiverName == null || receiverAddress == null || receiverContact == null) {
            throw new BusinessRuleException("A shipment needs receiver name, address and contact number.");
        }
        if (pickupPincode == null || pickupPincode.isBlank() || deliveryPincode == null || deliveryPincode.isBlank()) {
            throw new BusinessRuleException("A shipment needs both a pickup and a delivery pincode.");
        }
        if (actualWeight == null || actualWeight.signum() <= 0) {
            throw new BusinessRuleException("Actual weight must be greater than zero.");
        }
        if (numberOfPackages == null || numberOfPackages < 1) {
            this.numberOfPackages = 1;
        }
        if (declaredValue == null || declaredValue.signum() <= 0) {
            throw new BusinessRuleException("A shipment needs a declared value greater than zero.");
        }
        // The frontend derives both as the same sum of every item's own declared value —
        // on direct request, they can never legitimately differ. Only enforced when
        // invoiceValue is actually supplied (still optional in its own right; it only
        // drives the E-Way Bill mandatory-threshold decision).
        if (invoiceValue != null && invoiceValue.compareTo(declaredValue) != 0) {
            throw new BusinessRuleException("Invoice value must equal declared value.");
        }
        if (shipmentType == null) {
            this.shipmentType = ShipmentType.NON_DOCUMENT;
        }
        if (deliveryType == null) {
            this.deliveryType = DeliveryType.DOOR;
        }
        if (appointmentDelivery) {
            if (appointmentDate == null || blankToNull(appointmentTimeSlot) == null) {
                throw new BusinessRuleException(
                        "Appointment Delivery needs both a date and a time slot.");
            }
            this.appointmentTimeSlot = appointmentTimeSlot.trim();
        } else {
            this.appointmentDate = null;
            this.appointmentTimeSlot = null;
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
