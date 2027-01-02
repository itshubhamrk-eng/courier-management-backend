package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * List-row projection of a shipment.
 *
 * <p>{@code netAmount} is not a column on {@code shipments} — it lives on the separate
 * {@code shipment_charges} row this module writes at booking time (see {@code
 * ShipmentCharge}) — so the service batch-fetches it per page rather than per row, and
 * it comes in {@code null} only for a row that somehow has no charge record.
 */
@Schema(name = "ShipmentSummaryResponse", description = "Shipment list row")
public record ShipmentSummaryResponse(
        UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate,
        UUID bookingBranchId, UUID deliveryBranchId, UUID currentLocationId, UUID nextLocationId,
        /** The booking branch's own city — no longer a Delivery Branch pick at booking, see
         *  {@code Shipment.fromCity}/{@code toCity}. */
        String fromCity,
        /** The destination pincode/area's resolved city. */
        String toCity,
        /** The destination pincode typed at booking. */
        String deliveryPincode,
        /** District the destination pincode/area resolves to (list endpoint only; null elsewhere or when unresolved). */
        String toDistrict,
        UUID manifestId, UUID paymentModeId, DeliveryType deliveryType,
        String senderName, String senderContact, String receiverName, String receiverContact,
        BigDecimal chargeableWeight, BigDecimal netAmount,
        BigDecimal totalCommission, BigDecimal commissionOnBasicFreight,
        BigDecimal branchCommissionOnOtherAmount, BigDecimal companyCommissionOnBasicFreight,
        ShipmentStatus status, Instant deliveredAt, Instant createdDate, Long version,
        /** Current E-Way Bill's invoice number, null where the shipment has none —
         *  the THC's own INVOICE NO column. */
        String invoiceNumber,
        /** When the shipment was last IN_SCAN'd (received at a branch/hub) — the latest of
         *  possibly several such entries if it crossed more than one hop. Null until it's
         *  been received anywhere. */
        Instant receivedAt,
        /** The government-issued E-Way Bill number itself (distinct from {@link
         *  #invoiceNumber}) — null until Part-A has actually succeeded. The THC's own
         *  E-WAY BILL NO column. */
        String ewayBillNumber,
        /** Package count — the THC's own QTY column. */
        Integer numberOfPackages,
        /** Actual (not chargeable) weight in kg — the DRS page's own weight column. */
        BigDecimal actualWeight,
        /** True when this is a TBB shipment and the caller is not Company Admin: netAmount and
         *  every commission are null. Show them as hidden, never as 0. */
        boolean chargesHidden,
        /** Rate Not Setup: booked at zero charges, waiting for the customer's rate. */
        boolean rateNotSet,
        /** HUB, or CUSTOMER for a hub booking taken at the customer's premises. */
        BookedAt bookedAt,
        /** When the hub received a CUSTOMER booking; null while it is still at the customer. */
        Instant pickupReceivedAt,
        /** Book on behalf of: the hub that booked it for bookingBranchId; null for an ordinary booking. */
        UUID bookedByBranchId
) {

    /** This row with its money taken out — what a non-admin is shown for a TBB shipment. */
    public ShipmentSummaryResponse withChargesHidden() {
        return new ShipmentSummaryResponse(id, shipmentNumber, trackingNumber, bookingDate,
                bookingBranchId, deliveryBranchId, currentLocationId, nextLocationId,
                fromCity, toCity, deliveryPincode, toDistrict, manifestId, paymentModeId, deliveryType,
                senderName, senderContact, receiverName, receiverContact,
                chargeableWeight, null, null, null, null, null,
                status, deliveredAt, createdDate, version, invoiceNumber, receivedAt,
                ewayBillNumber, numberOfPackages, actualWeight, true, rateNotSet,
                bookedAt, pickupReceivedAt, bookedByBranchId);
    }
}
