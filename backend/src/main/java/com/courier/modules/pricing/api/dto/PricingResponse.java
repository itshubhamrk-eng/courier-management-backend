package com.courier.modules.pricing.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

/** Response of {@code POST /api/v1/pricing/calculate}. */
@Schema(name = "PricingResponse", description = "Matched route/rate, weights and the full charge breakup")
public record PricingResponse(
        UUID bookingBranchId,
        UUID deliveryBranchId,

        UUID matchedRouteId,
        String matchedRouteCode,

        UUID matchedRateId,
        String matchedRateCode,
        String matchedRateName,

        BigDecimal actualWeight,
        BigDecimal volumetricWeight,
        BigDecimal chargeableWeight,
        String weightUnit,

        @Schema(description = "The Freight Factor grid cell's own factor, or an accepted "
                + "caller override of it — null except on the Freight Factor fallback path "
                + "(matchedRouteId/matchedRateId both null).")
        BigDecimal appliedFreightFactor,

        ChargeBreakup chargeBreakup,

        @Schema(description = "True when a TBB shipment is priced by anyone but Company Admin: "
                + "weights stay, the matched rate and every amount are null")
        boolean chargesHidden
) {

    /** This quote with its rate and money taken out; weights and the matched route stay. */
    public PricingResponse withChargesHidden() {
        return new PricingResponse(bookingBranchId, deliveryBranchId, matchedRouteId, matchedRouteCode,
                null, null, null, actualWeight, volumetricWeight, chargeableWeight, weightUnit, null, null, true);
    }
}
