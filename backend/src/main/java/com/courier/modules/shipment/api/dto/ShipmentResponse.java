package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentType;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Full representation of a shipment, including its item grid. Nulls are serialised. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "ShipmentResponse", description = "Shipment in full, with its item grid")
public record ShipmentResponse(
        UUID id, UUID companyId,
        String shipmentNumber, String trackingNumber,
        LocalDate bookingDate,
        UUID bookingBranchId, UUID deliveryBranchId, UUID manifestId,
        @Schema(description = "The booking branch's own city, shown at booking instead of "
                + "a branch picker") String fromCity,
        @Schema(description = "The destination pincode/area's resolved city, shown at "
                + "booking instead of a Delivery Branch picker") String toCity,
        UUID currentLocationId, UUID nextLocationId,
        String pickupPincode, String deliveryPincode,
        @Schema(description = "The specific Area of deliveryPincode the operator picked at "
                + "booking, when that pincode has more than one; null for shipments booked "
                + "before this field existed") UUID destinationAreaId,
        String senderName, String senderAddress, String senderContact,
        String receiverName, String receiverAddress, String receiverContact,
        UUID serviceTypeId, UUID packageTypeId, UUID paymentModeId,
        ShipmentType shipmentType,
        LocalDate expectedDeliveryDate,
        BigDecimal actualWeight, BigDecimal volumetricWeight, BigDecimal chargeableWeight,
        BigDecimal declaredValue, Integer numberOfPackages,
        ShipmentStatus status,
        String remarks,
        boolean appointmentDelivery, LocalDate appointmentDate, String appointmentTimeSlot,
        boolean insuranceApplicable, DeliveryType deliveryType,
        Instant deliveredAt, String podPhotoUrl, String podSignatureUrl, String shipmentImageUrl,
        BigDecimal invoiceValue, boolean ewayBillRequired, EwayBillInfo ewayBill,
        UUID createdBy, String createdByName, Instant createdDate, UUID updatedBy, Instant updatedDate, Long version,
        @Schema(description = "STANDARD or MSRTC") String flowType,
        List<ShipmentItemResponse> items,
        String invoiceNumber, String dodText, String codText,
        @Schema(description = "Consignor GSTIN; null = unregistered or not given") String senderGstin,
        String senderTradeName, String senderPlace,
        @Schema(description = "Two-digit GST state code") String senderStateCode,
        String receiverGstin, String receiverTradeName, String receiverPlace, String receiverStateCode,
        @Schema(description = "Rate Not Setup: a TBB booking whose customer had no rate yet — booked at zero "
                + "charges, priced automatically once the rate is added") boolean rateNotSet,
        @Schema(description = "HUB, or CUSTOMER for a hub booking taken at the customer's premises") BookedAt bookedAt,
        @Schema(description = "When the hub received a CUSTOMER booking; null while it is still at the customer")
        Instant pickupReceivedAt,
        @Schema(description = "Business (TBB/credit) customer; null for a walk-in booking") UUID businessCustomerId,
        @Schema(description = "Minimum chargeable weight (kg) this shipment is priced at: the business "
                + "customer's own when set, else the company default. Only on the single-shipment fetch; "
                + "null elsewhere") BigDecimal minChargeableWeightKg,
        @Schema(description = "District the destination pincode (and picked area) resolves to; same source "
                + "as the list row's toDistrict. Only on the single-shipment fetch; null elsewhere or when "
                + "unresolved") String toDistrict,
        @Schema(description = "Book on behalf of: the hub that booked it for bookingBranchId (the parcel "
                + "started there); null for an ordinary booking") UUID bookedByBranchId,
        @Schema(description = "CFT its volume is weighed with (L x B x H cm / 27000 x CFT): the business "
                + "customer's own, else 6. Only on the single-shipment fetch; null elsewhere and for a "
                + "walk-in booking") BigDecimal cft
) {
    /** Same shipment with its destination district filled in. */
    public ShipmentResponse withToDistrict(String district) {
        return new ShipmentResponse(id, companyId, shipmentNumber, trackingNumber, bookingDate,
                bookingBranchId, deliveryBranchId, manifestId, fromCity, toCity, currentLocationId, nextLocationId,
                pickupPincode, deliveryPincode, destinationAreaId, senderName, senderAddress, senderContact,
                receiverName, receiverAddress, receiverContact, serviceTypeId, packageTypeId, paymentModeId,
                shipmentType, expectedDeliveryDate, actualWeight, volumetricWeight, chargeableWeight,
                declaredValue, numberOfPackages, status, remarks, appointmentDelivery, appointmentDate,
                appointmentTimeSlot, insuranceApplicable, deliveryType, deliveredAt, podPhotoUrl, podSignatureUrl,
                shipmentImageUrl, invoiceValue, ewayBillRequired, ewayBill, createdBy, createdByName, createdDate,
                updatedBy, updatedDate, version, flowType, items, invoiceNumber, dodText, codText,
                senderGstin, senderTradeName, senderPlace, senderStateCode,
                receiverGstin, receiverTradeName, receiverPlace, receiverStateCode,
                rateNotSet, bookedAt, pickupReceivedAt, businessCustomerId, minChargeableWeightKg, district, bookedByBranchId, cft);
    }

    /** The shipment's current E-Way Bill, read-only — plain fields only (no enum type),
     *  so this module never depends on {@code com.courier.modules.ewaybill}'s domain
     *  package, only its application interface (see {@code ShipmentMapper}). */
    @Schema(name = "ShipmentEwayBillInfo")
    public record EwayBillInfo(UUID id, String ewayBillNumber, String status, BigDecimal invoiceValue,
                               Instant validFrom, Instant validUntil, String documentUrl, String lastError,
                               String lastAttemptOutcome) {
    }
}
