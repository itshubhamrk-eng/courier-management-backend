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
     * keeps this default, and the retry then goes ahead as a fresh Part-A.
     */
    default LookupResult findByDocument(LookupRequest request) {
        return LookupResult.unsupported();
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
     * @param outcomeUnknown no answer came back (timeout, connection dropped after sending):
     *                       the bill may have been raised, so the next attempt looks it up first
     */
    record PartAResult(boolean success, String ewayBillNumber, Instant validFrom, Instant validUntil,
                       String providerName, String providerReference, String failureReason,
                       boolean outcomeUnknown) {
        public PartAResult(boolean success, String ewayBillNumber, Instant validFrom, Instant validUntil,
                           String providerName, String providerReference, String failureReason) {
            this(success, ewayBillNumber, validFrom, validUntil, providerName, providerReference, failureReason, false);
        }

        public static PartAResult success(String ewayBillNumber, Instant validFrom, Instant validUntil,
                                          String providerName, String providerReference) {
            return new PartAResult(true, ewayBillNumber, validFrom, validUntil, providerName, providerReference, null);
        }

        public static PartAResult failure(String providerName, String reason) {
            return new PartAResult(false, null, null, null, providerName, null, reason);
        }

        public static PartAResult unknown(String providerName, String reason) {
            return new PartAResult(false, null, null, null, providerName, null, reason, true);
        }
    }

    // ------------------------------------------------------------------------ Part-B

    /**
     * @param leg 1 for the first vehicle on the bill, 2 for the next dispatch leg, and so on
     */
    record PartBRequest(String ewayBillNumber, String vehicleNumber, String transporterId, String transportMode,
                        int leg, String requestId) {
        public PartBRequest(String ewayBillNumber, String vehicleNumber, String transporterId, String transportMode) {
            this(ewayBillNumber, vehicleNumber, transporterId, transportMode, 1, null);
        }
    }

    record PartBResult(boolean success, String providerReference, String failureReason, boolean outcomeUnknown) {
        public PartBResult(boolean success, String providerReference, String failureReason) {
            this(success, providerReference, failureReason, false);
        }

        public static PartBResult success(String providerReference) {
            return new PartBResult(true, providerReference, null);
        }

        public static PartBResult failure(String reason) {
            return new PartBResult(false, null, reason);
        }

        public static PartBResult unknown(String reason) {
            return new PartBResult(false, null, reason, true);
        }
    }

    // ------------------------------------------------------------------------ status / cancel

    record StatusResult(boolean found, String remoteStatus, String detail) {
        public static StatusResult notFound() {
            return new StatusResult(false, null, null);
        }
    }

    /**
     * @param reasonCode this system's {@code EwayBillCancelReason} name; the adapter maps it
     */
    record CancelRequest(String ewayBillNumber, String reasonCode, String remarks, String requestId) {
    }

    record LookupRequest(String documentType, String documentNumber, LocalDate documentDate,
                         String generatorGstin, String requestId) {
    }

    /**
     * @param supported false when the adapter has no lookup call
     */
    record LookupResult(boolean supported, boolean found, String ewayBillNumber, Instant validFrom,
                        Instant validUntil, String failureReason) {
        public static LookupResult unsupported() {
            return new LookupResult(false, false, null, null, null, null);
        }

        public static LookupResult notFound() {
            return new LookupResult(true, false, null, null, null, null);
        }

        public static LookupResult found(String ewayBillNumber, Instant validFrom, Instant validUntil) {
            return new LookupResult(true, true, ewayBillNumber, validFrom, validUntil, null);
        }

        public static LookupResult failure(String reason) {
            return new LookupResult(true, false, null, null, null, reason);
        }
    }

    record CancelResult(boolean success, String failureReason) {
        public static CancelResult ok() {
            return new CancelResult(true, null);
        }

        public static CancelResult failure(String reason) {
            return new CancelResult(false, reason);
        }
    }
}
