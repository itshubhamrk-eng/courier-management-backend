package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.ShipmentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Body of {@code PUT /api/v1/shipments/{id}}. Full replacement, only while the shipment is
 * still {@code BOOKED}. {@code bookingBranchId} is absent — immutable once booked.
 */
@Schema(name = "UpdateShipmentRequest", description = "Full replacement of a still-BOOKED shipment")
public record UpdateShipmentRequest(
        @NotNull Long version,
        @NotBlank @Size(max = 10) String pickupPincode,
        @NotBlank @Size(max = 10) String deliveryPincode,
        @NotBlank @Size(max = 150) String senderName,
        @NotBlank @Size(max = 500) String senderAddress,
        @NotBlank @Size(max = 20) String senderContact,
        @NotBlank @Size(max = 150) String receiverName,
        @NotBlank @Size(max = 500) String receiverAddress,
        @NotBlank @Size(max = 20) String receiverContact,
        @NotNull UUID serviceTypeId,
        UUID packageTypeId,
        @NotNull UUID paymentModeId,
        ShipmentType shipmentType,
        LocalDate bookingDate,
        @NotNull(message = "Declared Value is required")
        @DecimalMin(value = "0.0", inclusive = false, message = "must be greater than zero")
        BigDecimal declaredValue,
        @Min(1) Integer numberOfPackages,
        @Size(max = 500) String remarks,
        @DecimalMin(value = "0") BigDecimal otherCharges,
        @Schema(description = "Optional override of the Pricing Engine's own ODA charge — "
                + "typed at booking time when the operator needs to adjust it. Null uses the "
                + "engine's own computed value unchanged. GST is recomputed on the difference "
                + "at the booking branch's GST percentage.")
        @DecimalMin(value = "0") BigDecimal odaCharge,
        @Schema(description = "Only meaningful when this lane falls back to the Freight "
                + "Factor grid (no route/rate available) — raises the matched cell's own "
                + "factor. Must be greater than or equal to the matched factor.")
        @DecimalMin(value = "0.0", inclusive = false, message = "must be greater than zero")
        BigDecimal freightFactorOverride,
        @Valid List<ShipmentItemRequest> items,
        BigDecimal actualWeight,
        BigDecimal length,
        BigDecimal width,
        BigDecimal height,
        @DecimalMin(value = "0") BigDecimal invoiceValue,
        @Valid EwayBillBookingRequest ewayBill,
        UUID destinationAreaId,
        @DecimalMin(value = "0.0", inclusive = false, message = "must be greater than zero")
        BigDecimal ratePerKgOverride,
        @Schema(description = "When true, appointmentDate/appointmentTimeSlot are required "
                + "— refused with a 422 otherwise.")
        Boolean appointmentDelivery,
        @Schema(description = "Required only when appointmentDelivery is true")
        LocalDate appointmentDate,
        @Schema(description = "Free text, e.g. \"1:00-2:00\" — required only when "
                + "appointmentDelivery is true")
        @Size(max = 20) String appointmentTimeSlot,
        @Schema(description = "Optional, defaults to zero. Deliberately never taxed with "
                + "GST, unlike otherCharges.")
        @DecimalMin(value = "0") BigDecimal appointmentDeliveryCharge,
        @Schema(description = "When true, insurance is charged at 2% of freight instead of "
                + "the Pricing Engine's own rate-driven insurance figure. GST is recomputed "
                + "on the difference, same as odaCharge.")
        Boolean insuranceApplicable,
        @Schema(description = "Defaults to DOOR. OFFICE never charges extra — "
                + "doorDeliveryCharge is ignored server-side when this is OFFICE.")
        DeliveryType deliveryType,
        @Schema(description = "Optional, defaults to zero, meaningful only when deliveryType "
                + "is DOOR. Deliberately never taxed with GST, unlike otherCharges.")
        @DecimalMin(value = "0") BigDecimal doorDeliveryCharge,
        @Valid
        @Schema(description = "GST data for E-Way Bills: invoices and both parties' GSTIN / trade name / place. "
                + "Optional; on an edit, omit to keep what is stored.")
        ShipmentGstRequest gst,
        @Schema(description = "HUB or CUSTOMER; omit to keep. Changes only while BOOKED and on no manifest.")
        BookedAt bookedAt
) {
}
