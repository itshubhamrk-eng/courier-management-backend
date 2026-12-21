package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.command.CreateEwayBillCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.ewaybill.application.command.UpdateEwayBillCommand;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * E-Way Bill Management, auto-generated in two provider calls (see
 * {@code com.courier.modules.ewaybill.application.provider.EwayBillProvider}): Part-A at
 * booking time, Part-B at Manifest dispatch (vehicle assignment). Business rule this
 * module exists for: a shipment whose invoice value exceeds the company's own
 * configurable threshold ({@code CompanySettings.ewayBillMandatoryValue}, default
 * 49000.00) is mandatory; at or under it, one is optional. See {@code
 * MEMORY/modules/eway-bill.md}.
 *
 * <p><b>Three entry points create/advance a row:</b> {@link #requireBookingData}/
 * {@link #generatePartAForShipment}, called only by {@code ShipmentServiceImpl} from
 * inside the same {@code @Transactional} method that books or edits a shipment;
 * {@link #triggerPartBForShipments}, called only by {@code ManifestServiceImpl.dispatch}
 * once a vehicle is assigned; and the standalone {@link #create}/{@link #update} (a
 * company user manually attaching or amending an E-Way Bill, e.g. one obtained outside
 * this application during a provider outage).
 *
 * <p><b>Failure never blocks the caller.</b> {@link #requireBookingData} blocks booking
 * only when the mandatory <em>input data</em> (invoice number/date) is missing — that
 * predates this module's auto-generation and is unchanged. Once that gate passes, an
 * actual provider call failing (network, timeout, GSP rejection) is caught inside
 * {@link #generatePartAForShipment}/{@link #triggerPartBForShipments} and persisted as
 * {@code FAILED}; it is never rethrown, so it can never roll back a shipment booking or
 * a manifest dispatch. {@link #retry} is the one place a provider failure legitimately
 * throws — it is a direct, standalone user action, not embedded in an unrelated
 * transaction, and the user needs to see the result immediately.
 */
public interface EwayBillService {

    /** The invoice-value threshold in effect for the caller's company right now. */
    BigDecimal mandatoryThreshold();

    /** {@code invoiceValue > mandatoryThreshold()} — never hardcoded at any call site. */
    boolean isRequired(BigDecimal invoiceValue);

    /**
     * Called by {@code ShipmentServiceImpl.create}/{@code update} before the shipment is
     * persisted. No-op when {@code invoiceValue} does not exceed the threshold.
     * Otherwise requires {@code ewayBill} to carry at least an invoice number and date —
     * the minimum a Part-A request needs. Never calls the provider: a provider outcome
     * must never gate whether the shipment itself may be booked, only whether the data
     * to attempt one exists at all.
     *
     * @throws com.courier.shared.exception.BusinessRuleException exactly "E-Way Bill is
     *         mandatory because invoice value exceeds ₹49,000." (rendered with the actual
     *         threshold) when the minimum data is missing
     */
    void requireBookingData(BigDecimal invoiceValue, EwayBillDataCommand ewayBill);

    /**
     * Called by {@code ShipmentServiceImpl.create}/{@code update} after the shipment has
     * an id and {@link #requireBookingData} has already passed, whenever the shipment's
     * E-Way Bill is mandatory. Idempotent by (shipment, invoice number): a retry of the
     * exact same booking call (e.g. a client retry after a network blip) finds the row
     * it already created and, if Part-A already succeeded, does not call the provider
     * again. Any provider failure is caught and persisted as {@code FAILED} — this
     * method itself never throws for a provider-side reason.
     */
    EwayBill generatePartAForShipment(UUID shipmentId, EwayBillDataCommand ewayBill, ShipmentEwayBillContext context);

    /**
     * The optional manual-attach path: called by {@code ShipmentServiceImpl.create}/
     * {@code update} when {@code ewayBill} is supplied but the shipment's own invoice
     * value does not make one mandatory. No provider call — this is for recording an
     * E-Way Bill the operator already holds (a number typed in {@code ewayBill
     * .ewayBillNumber()} marks the row {@code GENERATED} directly; otherwise it is left
     * {@code PART_A_PENDING} for a later manual edit). No-op when {@code ewayBill} is
     * null. Finds the shipment's current row and updates it in place, or creates a
     * fresh one — never appends a second live row for the same booking call.
     */
    EwayBill upsertForShipment(UUID shipmentId, EwayBillDataCommand ewayBill);

    /**
     * The shipment was edited on a screen without E-Way Bill fields. A bill that has no number
     * yet takes over what changed and is sent again; an issued bill stays as it is.
     *
     * @throws com.courier.shared.exception.BusinessRuleException a call for the bill is running or
     *         got no answer, so a bill with the old data may exist
     */
    void refreshForShipment(UUID shipmentId, ShipmentEwayBillContext before, ShipmentEwayBillContext after);

    /** The shipment's value no longer needs a bill: one without a number is cancelled here. */
    void noLongerRequired(UUID shipmentId);

    /** The shipment's current E-Way Bill (newest non-cancelled row, or simply the newest
     *  if every row is cancelled), for Shipment Booking's own detail response. Empty when
     *  the shipment has never had one. */
    Optional<EwayBillSnapshot> findLatestForShipment(UUID shipmentId);

    /** Batch form of {@link #findLatestForShipment} — one query for a whole page of
     *  shipments (a THC's shipment list, a Shipment list page) rather than one per row.
     *  A shipment missing from the returned map has never had an E-Way Bill. */
    Map<UUID, EwayBillSnapshot> findLatestForShipments(Collection<UUID> shipmentIds);

    /**
     * Called by {@code ManifestServiceImpl.dispatch} once the vehicle/driver are
     * assigned, for every shipment on the manifest. Everything happens after the dispatch
     * commits: the vehicle is stored on each shipment's current bill, and sent at once when
     * the bill has its number, or as soon as Part-A gives it one. Dispatch itself can never
     * roll back because of it. See {@code EwayBillDispatchRecorder}.
     */
    void triggerPartBForShipments(Collection<UUID> shipmentIds, DispatchDetails details);

    /** @param fromBranchId the branch the vehicle leaves from */
    record DispatchDetails(String vehicleNumber, String transportMode, UUID fromBranchId) {
    }

    // ------------------------------------------------------------- standalone lifecycle

    EwayBill create(CreateEwayBillCommand command);

    EwayBill update(UUID id, UpdateEwayBillCommand command);

    EwayBill getById(UUID id);

    Page<EwayBill> search(UUID shipmentId, EwayBillStatus status, Pageable pageable);

    /**
     * Re-attempts whichever stage last failed: Part-A when the row has no
     * provider-issued number yet (never succeeded, or {@code EXPIRED}), Part-B
     * otherwise. Only legal from {@code FAILED}/{@code EXPIRED} — unlike the
     * booking-flow/dispatch-flow calls above, this is a direct user action and throws
     * on a provider failure so the user sees it immediately.
     *
     * <p>When the last attempt got no answer, the bill is looked up first, and nothing is sent
     * when that cannot tell whether it went through.
     *
     * @param checkedOnPortal the person looked on the portal and the earlier attempt did not go
     *                        through, so send again without looking it up
     * @throws com.courier.shared.exception.BusinessRuleException the row is not
     *         {@code FAILED}/{@code EXPIRED}, or the provider call itself fails
     */
    EwayBill retry(UUID id, boolean checkedOnPortal);

    /** Without having checked the portal. */
    default EwayBill retry(UUID id) {
        return retry(id, false);
    }

    /** A bill with its goods lines and what the checks say about them right now. */
    EwayBillDetail detail(UUID id);

    record EwayBillDetail(EwayBill bill, List<com.courier.modules.ewaybill.domain.EwayBillItem> lines,
                          EwayBillPreflight.Result checks) {
    }

    /**
     * Replaces the Part-A data of a bill that has no number yet and sends it again. When it is
     * refused once more the correction stays saved and the bill comes back {@code FAILED}.
     *
     * @throws com.courier.shared.exception.BusinessRuleException the bill has a number, is
     *         cancelled, has a call running, or its last attempt got no answer
     */
    EwayBill correct(UUID id, com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand command);

    /**
     * Asks for a longer validity, from 8 hours before to 8 hours after it ends. A person states
     * the true reason, where the goods are, and how far they still have to go.
     *
     * @throws com.courier.shared.exception.BusinessRuleException outside that time, bad data, or
     *         the provider refuses; the bill stays as it was
     */
    EwayBill extend(UUID id, ExtendCommand command);

    record ExtendCommand(com.courier.modules.ewaybill.domain.EwayBillExtendReason reason, String remarks,
                         String place, String pincode, int remainingKm) {
    }

    /**
     * Stores the E-Way Bill document (PDF/JPG/PNG) via the same {@code FileStoragePort}
     * Shipment Booking already uses — no second file-storage seam. Purely a document
     * attachment; it never changes the row's status.
     */
    String upload(UUID id, UploadCommand command);

    /**
     * Cancels an already-issued E-Way Bill with the provider first (when the row has a
     * provider-issued number), then marks the row {@code CANCELLED} — a row that never
     * got past Part-A has nothing to cancel remotely and is cancelled locally only.
     *
     * @throws com.courier.shared.exception.BusinessRuleException already cancelled, or
     *         the provider refuses/cannot be reached for the remote cancellation
     */
    EwayBill cancel(UUID id, String reasonCode, String remarks, boolean checkedOnPortal);

    /** Without having checked the portal. */
    default EwayBill cancel(UUID id, String reasonCode, String remarks) {
        return cancel(id, reasonCode, remarks, false);
    }

    /** Puts the number of a bill made on the portal onto a bill that has none. */
    EwayBill enterNumber(UUID id, String ewayBillNumber, Instant validUntil);

    /** A person put the vehicle on the bill on the portal after Part-B failed here. */
    EwayBill vehicleUpdatedOnPortal(UUID id);

    /** Without a reason: only for a bill that has no E-Way Bill number yet. */
    default EwayBill cancel(UUID id, String remarks) {
        return cancel(id, null, remarks);
    }

    /** The calls made to the provider for this bill, newest first. */
    List<com.courier.modules.ewaybill.domain.EwayBillEvent> events(UUID id);

    record UploadCommand(byte[] content, String filename, String contentType) {
    }

    /**
     * Everything {@link #generatePartAForShipment} needs from the shipment itself that
     * is not already user-typed on {@link EwayBillDataCommand} — sender/receiver
     * identity and a short product description, all readily available on an
     * already-built {@code Shipment}/its items. Kept separate from
     * {@code EwayBillDataCommand} because this module has no business accepting these
     * as freeform booking-screen input; they come from the shipment record itself.
     */
    record ShipmentEwayBillContext(
            String consignorName, String consignorAddress, String consignorPincode,
            String consigneeName, String consigneeAddress, String consigneePincode,
            String productDescription,
            PartyGst consignorGst, PartyGst consigneeGst,
            UUID invoiceId, List<GoodsLine> lines,
            /** Invoices on the shipment. Only a shipment with one gets an automatic bill. */
            int invoiceCount) {

        public ShipmentEwayBillContext {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public boolean sameConsignor(ShipmentEwayBillContext o) {
            return Objects.equals(consignorName, o.consignorName) && Objects.equals(consignorAddress, o.consignorAddress)
                    && Objects.equals(consignorPincode, o.consignorPincode)
                    && Objects.equals(consignorGst, o.consignorGst);
        }

        public boolean sameConsignee(ShipmentEwayBillContext o) {
            return Objects.equals(consigneeName, o.consigneeName) && Objects.equals(consigneeAddress, o.consigneeAddress)
                    && Objects.equals(consigneePincode, o.consigneePincode)
                    && Objects.equals(consigneeGst, o.consigneeGst);
        }

        public boolean sameGoods(ShipmentEwayBillContext o) {
            return comparable(lines).equals(comparable(o.lines));
        }

        /** In any order: lines stored in the same instant come back in no fixed order. */
        private static List<String> comparable(List<GoodsLine> lines) {
            return lines.stream().map(l -> l.plain().toString()).sorted().toList();
        }

        /** A shipment with one invoice. */
        public ShipmentEwayBillContext(String consignorName, String consignorAddress, String consignorPincode,
                                       String consigneeName, String consigneeAddress, String consigneePincode,
                                       String productDescription, PartyGst consignorGst, PartyGst consigneeGst,
                                       UUID invoiceId, List<GoodsLine> lines) {
            this(consignorName, consignorAddress, consignorPincode, consigneeName, consigneeAddress,
                    consigneePincode, productDescription, consignorGst, consigneeGst, invoiceId, lines, 1);
        }

        /** Pre-Phase-1 shape: no party GST data, invoice or goods lines. */
        public ShipmentEwayBillContext(String consignorName, String consignorAddress, String consignorPincode,
                                       String consigneeName, String consigneeAddress, String consigneePincode,
                                       String productDescription) {
            this(consignorName, consignorAddress, consignorPincode, consigneeName, consigneeAddress,
                    consigneePincode, productDescription, null, null, null, List.of());
        }
    }

    /** A party's GST identity as the shipment holds it. {@code gstin} null = unregistered. */
    record PartyGst(String gstin, String tradeName, String place, String stateCode) {
    }

    /** One goods line as the shipment's item grid holds it, for the bill's snapshot. */
    record GoodsLine(String productName, String hsnCode, BigDecimal quantity, String quantityUnit,
                     BigDecimal taxableValue, BigDecimal cgstRate, BigDecimal sgstRate,
                     BigDecimal igstRate, BigDecimal cessRate) {

        /** With numbers in one form: a stored 18.0000 is the 18 that was typed. */
        GoodsLine plain() {
            return new GoodsLine(productName, hsnCode, plain(quantity), quantityUnit, plain(taxableValue),
                    plain(cgstRate), plain(sgstRate), plain(igstRate), plain(cessRate));
        }

        private static BigDecimal plain(BigDecimal value) {
            return value == null ? null : value.stripTrailingZeros();
        }
    }

    /** Read-only projection Shipment Booking's own response embeds — deliberately not the
     *  {@link EwayBill} entity itself, so {@code shipment.api} never depends on this
     *  module's domain package (only its application interface). */
    record EwayBillSnapshot(UUID id, String ewayBillNumber, String status, String invoiceNumber,
                            BigDecimal invoiceValue, Instant validFrom, Instant validUntil,
                            String documentUrl, String lastError,
                            /** From a GSP's test environment: no legal meaning. The number starts with TEST. */
                            boolean testBill,
                            /** How the last call ended ({@code EwayBillAttemptOutcome} name), null when none did. */
                            String lastAttemptOutcome) {
    }
}
