package com.courier.modules.ewaybill.application.provider;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * The seam between "raise/amend an E-Way Bill" and whichever government/GSP network
 * actually does it — today that is {@code UnconfiguredEwayBillProvider} (no production
 * credentials exist in this deployment); a real GSP integration is a second
 * implementation of this interface selected by configuration (see
 * {@code EwayBillProviderConfig}), with no change to {@code EwayBillServiceImpl} or
 * Shipment Booking/Manifest dispatch. The same split {@code FileStoragePort} draws for
 * object storage and {@code PaymentGatewayPort} draws for Razorpay.
 *
 * <p>Every operation returns an outcome record rather than throwing for an ordinary
 * business failure (not configured, rejected, timed out) — {@code EwayBillServiceImpl}
 * persists that outcome as {@code FAILED} and moves on; it must never let a provider
 * failure roll back a shipment booking or a manifest dispatch. An implementation may
 * still let an unexpected {@link RuntimeException} escape for a truly exceptional
 * failure (e.g. a bug in request construction) — callers catch defensively regardless.
 */
public interface EwayBillProvider {

    /** Raises Part-A: invoice + consignor/consignee. Called once per shipment (by
     *  invoice number) at booking time, and again on {@code retry} when Part-A itself
     *  never succeeded or the row expired. */
    PartAResult generatePartA(PartARequest request);

    /** Adds/replaces the transport details on an already-issued E-Way Bill. Called at
     *  Manifest dispatch (vehicle assignment) and again on {@code retry} when Part-A
     *  already succeeded but Part-B did not. */
    PartBResult updatePartB(PartBRequest request);

    /** Polls the provider's own current status for an already-issued number — used to
     *  detect e.g. an out-of-band cancellation or expiry. Never mutates anything itself. */
    StatusResult getStatus(String ewayBillNumber);

    /** Withdraws an already-issued E-Way Bill. A row that never got past Part-A (no
     *  number yet) has nothing to cancel remotely — {@code EwayBillServiceImpl} skips
     *  calling this in that case. */
    CancelResult cancel(CancelRequest request);

    /**
     * Looks up an E-Way Bill already raised for a document (invoice), so a Part-A whose
     * earlier attempt timed out is not raised twice. An adapter whose API has no such call
     * keeps this default, and a person then has to check the portal before a retry.
     */
    default LookupResult findByDocument(LookupRequest request) {
        return LookupResult.unsupported();
    }

    /** Reads an issued bill and says whether this vehicle is already on it, so a Part-B whose
     *  earlier attempt timed out is not sent twice. */
    default VehicleLookupResult findVehicle(String ewayBillNumber, String vehicleNumber) {
        return VehicleLookupResult.unsupported();
    }

    /** Asks for a longer validity. Allowed only around the expiry time and for a true reason. */
    default ExtendResult extend(ExtendRequest request) {
        return ExtendResult.failure(FailureKind.REJECTED, "This E-Way Bill provider cannot extend a bill.");
    }

    /** Logs in without raising anything, so an administrator can check an account. */
    default ConnectionResult testConnection() {
        return new ConnectionResult(false, false, "This E-Way Bill provider has no connection test.");
    }

    /** Why a call did not succeed. It decides whether and how the call may be repeated. */
    enum FailureKind {
        /** Answered and refused. The same data will be refused again. */
        REJECTED,
        /** Sent, but no answer: it may have gone through. Look before repeating. */
        UNKNOWN,
        /** Never reached the provider, or the provider said the government system is down. */
        UNAVAILABLE,
        /** The login or the account was refused. Nothing works until it is fixed. */
        ACCOUNT
    }

    // ------------------------------------------------------------------------ Part-A

    /**
     * Everything Part-A states, from the bill's own snapshot. The enum-valued fields carry
     * this system's names ({@code OUTWARD}, {@code SUPPLY}, {@code NOS}, ...); a real
     * adapter maps them to whatever codes its API documents.
     */
    record PartARequest(
            String invoiceNumber, LocalDate invoiceDate, BigDecimal invoiceValue,
            String documentType, String documentNumber, LocalDate documentDate,
            String consignorGstin, String consignorName, String consignorAddress, String consignorPincode,
            String consigneeGstin, String consigneeName, String consigneeAddress, String consigneePincode,
            String productDescription,
            String supplyType, String subSupplyType, String transactionType,
            String consignorTradeName, String consignorPlace, String consignorStateCode,
            String consigneeTradeName, String consigneePlace, String consigneeStateCode,
            BigDecimal taxableValue, BigDecimal cgstAmount, BigDecimal sgstAmount,
            BigDecimal igstAmount, BigDecimal cessAmount,
            Integer distanceKm,
            java.util.List<Line> lines,
            String transporterId,
            /** One per attempt. An adapter whose API takes a client request id sends it. */
            String requestId) {

        public PartARequest {
            lines = lines == null ? java.util.List.of() : java.util.List.copyOf(lines);
        }

        /** Without transporter and request id (Phase 1 callers). */
        public PartARequest(String invoiceNumber, LocalDate invoiceDate, BigDecimal invoiceValue,
                            String documentType, String documentNumber, LocalDate documentDate,
                            String consignorGstin, String consignorName, String consignorAddress, String consignorPincode,
                            String consigneeGstin, String consigneeName, String consigneeAddress, String consigneePincode,
                            String productDescription,
                            String supplyType, String subSupplyType, String transactionType,
                            String consignorTradeName, String consignorPlace, String consignorStateCode,
                            String consigneeTradeName, String consigneePlace, String consigneeStateCode,
                            BigDecimal taxableValue, BigDecimal cgstAmount, BigDecimal sgstAmount,
                            BigDecimal igstAmount, BigDecimal cessAmount,
                            Integer distanceKm, java.util.List<Line> lines) {
            this(invoiceNumber, invoiceDate, invoiceValue, documentType, documentNumber, documentDate,
                    consignorGstin, consignorName, consignorAddress, consignorPincode,
                    consigneeGstin, consigneeName, consigneeAddress, consigneePincode, productDescription,
                    supplyType, subSupplyType, transactionType,
                    consignorTradeName, consignorPlace, consignorStateCode,
                    consigneeTradeName, consigneePlace, consigneeStateCode,
                    taxableValue, cgstAmount, sgstAmount, igstAmount, cessAmount, distanceKm, lines, null, null);
        }

        public PartARequest withCall(String transporterId, String requestId) {
            return new PartARequest(invoiceNumber, invoiceDate, invoiceValue, documentType, documentNumber,
                    documentDate, consignorGstin, consignorName, consignorAddress, consignorPincode,
                    consigneeGstin, consigneeName, consigneeAddress, consigneePincode, productDescription,
                    supplyType, subSupplyType, transactionType,
                    consignorTradeName, consignorPlace, consignorStateCode,
                    consigneeTradeName, consigneePlace, consigneeStateCode,
                    taxableValue, cgstAmount, sgstAmount, igstAmount, cessAmount, distanceKm, lines,
                    transporterId, requestId);
        }
    }

    record Line(String productName, String hsnCode, BigDecimal quantity, String quantityUnit,
                BigDecimal taxableValue, BigDecimal cgstRate, BigDecimal sgstRate,
                BigDecimal igstRate, BigDecimal cessRate) {
    }

    /**
     * @param failureKind null on success
     * @param errorCode   the provider's or the government's own code, when it gave one
     */
    record PartAResult(boolean success, String ewayBillNumber, Instant validFrom, Instant validUntil,
                       String providerName, String providerReference, String failureReason,
                       FailureKind failureKind, String errorCode) {

        public boolean outcomeUnknown() {
            return failureKind == FailureKind.UNKNOWN;
        }

        public static PartAResult success(String ewayBillNumber, Instant validFrom, Instant validUntil,
                                          String providerName, String providerReference) {
            return new PartAResult(true, ewayBillNumber, validFrom, validUntil, providerName, providerReference,
                    null, null, null);
        }

        public static PartAResult of(FailureKind kind, String providerName, String reason, String errorCode) {
            return new PartAResult(false, null, null, null, providerName, null, reason, kind, errorCode);
        }

        public static PartAResult failure(String providerName, String reason) {
            return of(FailureKind.REJECTED, providerName, reason, null);
        }

        public static PartAResult rejected(String providerName, String reason, String errorCode) {
            return of(FailureKind.REJECTED, providerName, reason, errorCode);
        }

        public static PartAResult unknown(String providerName, String reason) {
            return of(FailureKind.UNKNOWN, providerName, reason, null);
        }

        public static PartAResult unavailable(String providerName, String reason) {
            return of(FailureKind.UNAVAILABLE, providerName, reason, null);
        }

        public static PartAResult accountRefused(String providerName, String reason) {
            return of(FailureKind.ACCOUNT, providerName, reason, null);
        }
    }

    // ------------------------------------------------------------------------ Part-B

    /**
     * @param fromPlace     where the vehicle starts from, with its GST state code
     * @param leg           1 for the first vehicle on the bill, 2 for the next dispatch leg, and so on
     */
    record PartBRequest(String ewayBillNumber, String vehicleNumber, String transporterId, String transportMode,
                        String fromPlace, String fromStateCode, int leg, String requestId) {
        public PartBRequest(String ewayBillNumber, String vehicleNumber, String transporterId, String transportMode) {
            this(ewayBillNumber, vehicleNumber, transporterId, transportMode, null, null, 1, null);
        }
    }

    /**
     * @param validUntil the validity starts with the first vehicle, so it arrives here; null when
     *                   the reply had none
     */
    record PartBResult(boolean success, String providerReference, Instant validFrom, Instant validUntil,
                       String failureReason, FailureKind failureKind, String errorCode) {

        public boolean outcomeUnknown() {
            return failureKind == FailureKind.UNKNOWN;
        }

        public static PartBResult success(String providerReference) {
            return success(providerReference, null, null);
        }

        public static PartBResult success(String providerReference, Instant validFrom, Instant validUntil) {
            return new PartBResult(true, providerReference, validFrom, validUntil, null, null, null);
        }

        public static PartBResult of(FailureKind kind, String reason, String errorCode) {
            return new PartBResult(false, null, null, null, reason, kind, errorCode);
        }

        public static PartBResult failure(String reason) {
            return of(FailureKind.REJECTED, reason, null);
        }

        public static PartBResult unknown(String reason) {
            return of(FailureKind.UNKNOWN, reason, null);
        }

        public static PartBResult unavailable(String reason) {
            return of(FailureKind.UNAVAILABLE, reason, null);
        }

        public static PartBResult accountRefused(String reason) {
            return of(FailureKind.ACCOUNT, reason, null);
        }
    }

    /** @param supported false when the adapter cannot read a bill back */
    record VehicleLookupResult(boolean supported, boolean found, Instant validUntil, String failureReason,
                               FailureKind failureKind) {
        public static VehicleLookupResult unsupported() {
            return new VehicleLookupResult(false, false, null, null, null);
        }

        public static VehicleLookupResult notFound() {
            return new VehicleLookupResult(true, false, null, null, null);
        }

        public static VehicleLookupResult found(Instant validUntil) {
            return new VehicleLookupResult(true, true, validUntil, null, null);
        }

        public static VehicleLookupResult failure(String reason) {
            return failure(FailureKind.UNKNOWN, reason);
        }

        public static VehicleLookupResult failure(FailureKind kind, String reason) {
            return new VehicleLookupResult(true, false, null, reason, kind);
        }
    }

    // ------------------------------------------------------------------------ extend / connection

    /** @param reasonCode this system's {@code EwayBillExtendReason} name; the adapter maps it */
    record ExtendRequest(String ewayBillNumber, String vehicleNumber, String fromPlace, String fromStateCode,
                         String fromPincode, int remainingKm, String reasonCode, String remarks, String requestId) {
    }

    record ExtendResult(boolean success, Instant validUntil, FailureKind failureKind, String failureReason) {
        public static ExtendResult ok(Instant validUntil) {
            return new ExtendResult(true, validUntil, null, null);
        }

        public static ExtendResult failure(FailureKind kind, String reason) {
            return new ExtendResult(false, null, kind, reason);
        }
    }

    /** @param message shown to the administrator, so it must not hold a secret */
    record ConnectionResult(boolean supported, boolean ok, String message) {
    }

    // ------------------------------------------------------------------------ status / cancel

    /** @param failureKind why the state could not be read; null when it was, or no such bill exists */
    record StatusResult(boolean found, String remoteStatus, String detail, FailureKind failureKind) {
        public StatusResult(boolean found, String remoteStatus, String detail) {
            this(found, remoteStatus, detail, null);
        }

        public static StatusResult failure(FailureKind kind, String reason) {
            return new StatusResult(false, null, reason, kind);
        }

        public static StatusResult notFound() {
            return new StatusResult(false, null, null);
        }
    }

    /**
     * @param reasonCode this system's {@code EwayBillCancelReason} name; the adapter maps it
     */
    record CancelRequest(String ewayBillNumber, String reasonCode, String remarks, String requestId) {
    }

    /** @param consignorGstin the parties, null when unregistered: a transporter files for many
     *                         customers, whose document numbers may be the same */
    record LookupRequest(String documentType, String documentNumber, LocalDate documentDate,
                         String generatorGstin, String consignorGstin, String consigneeGstin, String requestId) {
    }

    /**
     * @param supported false when the adapter has no lookup call
     */
    record LookupResult(boolean supported, boolean found, String ewayBillNumber, Instant validFrom,
                        Instant validUntil, String failureReason, FailureKind failureKind) {
        public static LookupResult unsupported() {
            return new LookupResult(false, false, null, null, null, null, null);
        }

        public static LookupResult notFound() {
            return new LookupResult(true, false, null, null, null, null, null);
        }

        public static LookupResult found(String ewayBillNumber, Instant validFrom, Instant validUntil) {
            return new LookupResult(true, true, ewayBillNumber, validFrom, validUntil, null, null);
        }

        public static LookupResult failure(String reason) {
            return failure(FailureKind.UNKNOWN, reason);
        }

        public static LookupResult failure(FailureKind kind, String reason) {
            return new LookupResult(true, false, null, null, null, reason, kind);
        }
    }

    record CancelResult(boolean success, String failureReason, FailureKind failureKind, String errorCode) {
        public static CancelResult ok() {
            return new CancelResult(true, null, null, null);
        }

        public static CancelResult of(FailureKind kind, String reason, String errorCode) {
            return new CancelResult(false, reason, kind, errorCode);
        }

        public static CancelResult failure(String reason) {
            return of(FailureKind.REJECTED, reason, null);
        }
    }
}
