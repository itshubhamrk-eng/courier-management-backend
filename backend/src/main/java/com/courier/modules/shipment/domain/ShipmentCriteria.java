package com.courier.modules.shipment.domain;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Filter criteria for a shipment search. Every field optional; null means "do not
 * constrain". Lives in {@code domain} so controller and service share it, the same
 * convention {@code CustomerCriteria} follows.
 *
 * @param statuses         match any of these statuses
 * @param bookingBranchId  the booking branch
 * @param deliveryBranchId the delivery branch
 * @param currentLocationId where the shipment physically is right now — Manifest Creation's
 *                          "shipments I can manifest from here" query for a crossing hub
 *                          use this instead of {@code bookingBranchId}, since a shipment
 *                          past its first crossing hop is no longer at its booking branch
 * @param nextLocationId    the shipment's next stop (a crossing hub, or the delivery
 *                          branch once every hop is done) — Manifest Creation's "which branch
 *                          can I manifest this shipment to" uses this instead of
 *                          {@code deliveryBranchId} for the same reason
 * @param manifestId       shipments scanned onto this manifest — Shipment Movement's own
 *                         "Search Manifest -&gt; Display Shipments" (Manifest Creation) and
 *                         Dispatch screens filter by this
 * @param bookingDateFrom  inclusive
 * @param bookingDateTo    inclusive
 * @param deliveredDateFrom inclusive, matched against {@code DeliveryAssignment.deliveredAt}
 *                          (day boundaries in UTC) — a Delivery Report filter, not a column
 *                          on {@code Shipment} itself, so the service resolves it via a
 *                          separate id lookup rather than a predicate on this entity
 * @param deliveredDateTo   inclusive
 * @param paymentModeId    the shipment's payment mode (Paid / To-Pay / Credit)
 * @param search           free text over shipment number and tracking number
 * @param toCity           Manifest Creation's destination-city match — the resolved destination
 *                         city text stored on the shipment (see {@code Shipment.toCity}),
 *                         for a shipment that has no delivery branch yet
 * @param unassignedDeliveryBranch when true, only shipments with no {@code deliveryBranchId}
 *                         resolved yet — Manifest Creation's own eligibility filter, paired with
 *                         {@code toCity}
 * @param flowType         only shipments of this flow; null means both
 * @param parentCustomerId only shipments booked for this parent business customer or one of its
 *                         child customers (resolved by the service through the customer link)
 * @param excludeLegacy    when true, shipments imported from the old software
 *                         ({@code Shipment.legacyImport}) are left out — the POD Review views use
 *                         this so history-only rows never show up as "pending POD upload"
 * @param rateNotSet       when true, only shipments booked without a customer rate and still
 *                         waiting for one ({@code Shipment.rateNotSet}) — the Rate Not Setup report
 * @param awaitingPickup   true = only shipments booked at the customer and not yet received at the hub
 *                         ({@code Shipment.isAwaitingPickup}); false = leave those out
 * @param pendingDeliveryAt  what this branch or hub still has to deliver: addressed to it, or at it with
 *                           no delivery branch (a hub's own deliveries). A parcel addressed to it but
 *                           waiting for a manifest at another hub is not there yet, so it is left out
 */
public record ShipmentCriteria(
        Set<ShipmentStatus> statuses,
        UUID bookingBranchId,
        UUID deliveryBranchId,
        UUID currentLocationId,
        UUID nextLocationId,
        UUID manifestId,
        LocalDate bookingDateFrom,
        LocalDate bookingDateTo,
        LocalDate deliveredDateFrom,
        LocalDate deliveredDateTo,
        UUID paymentModeId,
        String search,
        String toCity,
        Boolean unassignedDeliveryBranch,
        FlowType flowType,
        Boolean excludeLegacy,
        UUID parentCustomerId,
        Boolean rateNotSet,
        Boolean awaitingPickup,
        UUID pendingDeliveryAt
) {
    /** Before Pending Delivery's own filter. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch, FlowType flowType, Boolean excludeLegacy,
                            UUID parentCustomerId, Boolean rateNotSet, Boolean awaitingPickup) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId, rateNotSet,
                awaitingPickup, null);
    }

    /** The same criteria limited to what this branch or hub still has to deliver. */
    public ShipmentCriteria withPendingDeliveryAt(UUID branchId) {
        return new ShipmentCriteria(statuses, bookingBranchId, deliveryBranchId, currentLocationId,
                nextLocationId, manifestId, bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo,
                paymentModeId, search, toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId,
                rateNotSet, awaitingPickup, branchId);
    }

    /** Before Booked at Customer: no awaiting-pickup filter. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch, FlowType flowType, Boolean excludeLegacy,
                            UUID parentCustomerId, Boolean rateNotSet) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId, rateNotSet, null);
    }

    /** The same criteria keeping only ({@code true}) or leaving out ({@code false}) shipments still at the customer. */
    public ShipmentCriteria withAwaitingPickup(Boolean awaiting) {
        return new ShipmentCriteria(statuses, bookingBranchId, deliveryBranchId, currentLocationId,
                nextLocationId, manifestId, bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo,
                paymentModeId, search, toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId,
                rateNotSet, awaiting, pendingDeliveryAt);
    }

    /** Before the Rate Not Setup report: no rate-not-set filter. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch, FlowType flowType, Boolean excludeLegacy,
                            UUID parentCustomerId) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId, null);
    }

    /** The same criteria limited to shipments still waiting for a customer rate. */
    public ShipmentCriteria withRateNotSet() {
        return new ShipmentCriteria(statuses, bookingBranchId, deliveryBranchId, currentLocationId,
                nextLocationId, manifestId, bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo,
                paymentModeId, search, toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentCustomerId,
                Boolean.TRUE, awaitingPickup, pendingDeliveryAt);
    }

    /** Before the parent-customer filter: every customer. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch, FlowType flowType, Boolean excludeLegacy) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, flowType, excludeLegacy, null);
    }

    /** Before the legacy import: no legacy filter. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch, FlowType flowType) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, flowType, null);
    }

    /** The same criteria with legacy-imported shipments excluded. */
    public ShipmentCriteria withoutLegacy() {
        return new ShipmentCriteria(statuses, bookingBranchId, deliveryBranchId, currentLocationId,
                nextLocationId, manifestId, bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo,
                paymentModeId, search, toCity, unassignedDeliveryBranch, flowType, Boolean.TRUE, parentCustomerId,
                rateNotSet, awaitingPickup, pendingDeliveryAt);
    }

    /** The same criteria limited to one parent business customer and its child customers. */
    public ShipmentCriteria withParentCustomer(UUID parentId) {
        return new ShipmentCriteria(statuses, bookingBranchId, deliveryBranchId, currentLocationId,
                nextLocationId, manifestId, bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo,
                paymentModeId, search, toCity, unassignedDeliveryBranch, flowType, excludeLegacy, parentId,
                rateNotSet, awaitingPickup, pendingDeliveryAt);
    }

    /** The original shape, before MSRTC: no flow filter. */
    public ShipmentCriteria(Set<ShipmentStatus> statuses, UUID bookingBranchId, UUID deliveryBranchId,
                            UUID currentLocationId, UUID nextLocationId, UUID manifestId,
                            LocalDate bookingDateFrom, LocalDate bookingDateTo, LocalDate deliveredDateFrom,
                            LocalDate deliveredDateTo, UUID paymentModeId, String search, String toCity,
                            Boolean unassignedDeliveryBranch) {
        this(statuses, bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId, manifestId,
                bookingDateFrom, bookingDateTo, deliveredDateFrom, deliveredDateTo, paymentModeId, search,
                toCity, unassignedDeliveryBranch, null, null);
    }


    public static ShipmentCriteria none() {
        return new ShipmentCriteria(null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }
}
