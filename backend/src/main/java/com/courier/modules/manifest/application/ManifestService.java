package com.courier.modules.manifest.application;

import com.courier.modules.manifest.application.command.CreateManifestCommand;
import com.courier.modules.manifest.application.command.UpdateManifestCommand;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestCriteria;
import com.courier.modules.manifest.domain.ManifestSummaryStats;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The minimal Manifest module Shipment Movement needs underneath it — see
 * {@code Manifest}'s own class-level note and V19's migration comment for why this
 * exists at all. {@code COMPANY_ADMIN}/{@code BRANCH_MANAGER}/{@code OPERATOR} write,
 * any authenticated company user reads, matching Shipment Booking's own tiers exactly
 * (the same desks that book also manifest).
 */
public interface ManifestService {

    /**
     * Every id in {@code command.shipmentIds()} must exist, be {@code BOOKED}, and carry
     * exactly {@code command.bookingBranchId()}/{@code command.deliveryBranchId()} — a
     * manifest can never group shipments travelling different lanes. Transitions each to
     * {@code MANIFEST_CREATED} and stamps its {@code manifestId}.
     */
    Manifest create(CreateManifestCommand command);

    /** How many of the manifest's shipments have been hub out-scanned. */
    int outScannedCount(UUID manifestId);

    /** Shipments about to be dispatched that need an E-Way Bill and have no valid one. Never stops a dispatch. */
    java.util.List<EwayBillWarning> ewayBillWarnings(UUID manifestId);

    record EwayBillWarning(String shipmentNumber, String reason) {
    }

    /** Edits a manifest that is still {@code CREATED}: destination, trip details and shipments. */
    Manifest update(UUID id, UpdateManifestCommand command);

    Manifest getById(UUID id);

    Page<Manifest> search(ManifestCriteria criteria, Pageable pageable);

    /**
     * Unpaged shipment-count/weight/package totals over every manifest matching
     * {@code criteria} — the Manifest Finalization Report summary row, same filters as {@link #search}
     * minus paging.
     */
    ManifestSummaryStats summaryStats(ManifestCriteria criteria);

    /**
     * Assigns the vehicle and driver and moves the manifest to {@code DISPATCHED}, after
     * checking (via {@code ShipmentService.findManifestCreatedShipments}) that it has at
     * least one shipment, then moves every one of them to {@code DISPATCHED} too (via
     * {@code ShipmentService.transitionToDispatched}) in the same transaction. Refuses a
     * manifest already dispatched, an inactive/foreign vehicle, or a driver id that is
     * not a real user of this company. {@code departureTime} is operator-entered and
     * optional — null falls back to the dispatch moment itself. {@code fuelCost}/
     * {@code driverAdvance}/{@code tollAmount}/{@code otherAmount} are all optional trip
     * expenses, stored as entered with no validation beyond non-negative.
     */
    default Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, Instant departureTime,
            BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount, BigDecimal otherAmount) {
        return dispatch(id, vehicleId, driverUserId, null, null, departureTime,
                fuelCost, driverAdvance, tollAmount, otherAmount);
    }

    /**
     * Same as above, but the driver may be typed in instead of picked: {@code driverName} +
     * {@code driverMobile} are stored on the manifest itself, and {@code driverUserId} is
     * then optional. Either a driver user id or a driver name is required.
     */
    default Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, String driverName, String driverMobile,
            Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount,
            BigDecimal otherAmount) {
        return dispatch(id, vehicleId, driverUserId, driverName, driverMobile, departureTime,
                fuelCost, driverAdvance, tollAmount, otherAmount, null);
    }

    /** Same, plus the vehicle {@code hireCharge} agreed for this trip (optional). */
    Manifest dispatch(UUID id, UUID vehicleId, UUID driverUserId, String driverName, String driverMobile,
            Instant departureTime, BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount,
            BigDecimal otherAmount, BigDecimal hireCharge);

    /**
     * Removes one shipment from a still-{@code CREATED} manifest, reverting it to
     * {@code BOOKED} (via {@code ShipmentService.detachFromManifest}) so it can be picked
     * up by a future manifest. Refuses a manifest already dispatched, or a shipment that
     * isn't actually on this manifest.
     */
    void removeShipment(UUID manifestId, UUID shipmentId);

    /**
     * Deletes a still-{@code CREATED} manifest: every shipment on it comes off (back to
     * {@code BOOKED}, or {@code READY_FOR_MANIFEST} at a hub, via
     * {@code ShipmentService.detachFromManifest}) and the manifest is cancelled. Refuses one
     * already dispatched or cancelled.
     */
    void delete(UUID manifestId);

    /**
     * Cancels a manifest that was dispatched by mistake. Only while every shipment that left on it
     * is still in transit on it: they go back to the branch or hub that sent them (via
     * {@code ShipmentService.undoDispatch}), ready for another manifest. The dispatch message
     * already sent to the customer is not recalled, and the next dispatch does not send it again
     * (one per shipment). The next dispatch does put its own vehicle on the E-Way Bill.
     */
    Manifest cancelDispatched(UUID manifestId, String reason);

    /**
     * Called when a shipment on this manifest creation was cancelled (and has already left it): if the sheet
     * has no live shipment left and has not been dispatched, it is cancelled too. A no-op otherwise.
     * Internal — driven by {@link ManifestCancellationListener}, not exposed over REST.
     */
    void cancelIfEmpty(UUID manifestId);

    /**
     * Called when a shipment that travelled on this manifest was received: once none of its shipments
     * is still on the road, the manifest is completed as of {@code receivedAt}. A manifest received
     * short stays dispatched until the rest arrives. A no-op for a manifest that is not dispatched.
     * Internal — driven by {@link ManifestReceivedListener}, not exposed over REST.
     */
    void completeIfReceived(UUID manifestId, Instant receivedAt);

    /** Result of a successful OTP request — never the raw code itself, only enough for the
     *  UI to tell the operator where it went and how long it lasts. */
    record DispatchOtpIssued(String maskedMobile, int expiresInMinutes) {
    }

    /**
     * Generates a 4-digit OTP, stores its hash against the manifest for {@code
     * driverUserId}, and sends it to that driver's mobile over the company's configured
     * SMS channel (Communication Center) — falling back to the same log-only sender every
     * other unwired notification in this project uses when no real gateway is configured.
     * Refuses a manifest already dispatched, an unknown driver, or a driver with no mobile
     * number on file.
     */
    DispatchOtpIssued requestDispatchOtp(UUID manifestId, UUID driverUserId);

    /**
     * Verifies {@code otp} against the manifest's currently-issued code for {@code
     * driverUserId} — a wrong code counts against a small attempt limit before the code is
     * invalidated outright and a fresh one must be requested. Verification is currently
     * optional: {@link #dispatch} does not require it to have succeeded first.
     */
    void verifyDispatchOtp(UUID manifestId, UUID driverUserId, String otp);
}
