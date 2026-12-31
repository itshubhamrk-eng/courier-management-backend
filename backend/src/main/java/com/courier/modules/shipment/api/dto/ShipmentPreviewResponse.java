package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** What a booking would cost, priced exactly as {@code POST /shipments} would price it. Nothing is saved. */
@Schema(name = "ShipmentPreviewResponse")
public record ShipmentPreviewResponse(
        BigDecimal actualWeight,
        BigDecimal volumetricWeight,
        BigDecimal chargeableWeight,
        String destinationCityName,
        String weightSlabLabel,
        BigDecimal ratePerKg,
        @Schema(description = "An E-Way Bill must be entered before booking (invoice value at or above the company threshold)")
        boolean ewayBillRequired,
        @Schema(description = "Booking branch wallet covers the net amount; null unless the payment mode collects at booking")
        Boolean walletSufficient,
        BigDecimal walletAvailable,
        @Schema(description = "Same breakup GET /shipments/{id}/charges returns after booking; shipmentId is null")
        ShipmentChargeResponse charges,
        @Schema(description = "True for a TBB booking previewed by anyone but Company Admin: the booking "
                + "is still priced (and will be stored at that price), but ratePerKg and every charge are null")
        boolean chargesHidden,
        @Schema(description = "Rate Not Setup: a TBB booking whose customer has no rate for this lane. Booking "
                + "goes through at zero charges and is priced automatically once the rate is added")
        boolean rateNotSet
) {

    /** This preview with the price taken out; weights, city and E-Way Bill flag stay. */
    public ShipmentPreviewResponse withChargesHidden() {
        return new ShipmentPreviewResponse(actualWeight, volumetricWeight, chargeableWeight, destinationCityName,
                weightSlabLabel, null, ewayBillRequired, walletSufficient, walletAvailable,
                charges == null ? null : charges.hidden(), true, rateNotSet);
    }
}
