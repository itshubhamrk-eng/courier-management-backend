package com.courier.modules.districtfreight.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(name = "FreightCalculationRequest", description = "From Station + destination pincode (+ optional Area) + chargeable weight")
public record FreightCalculationRequest(
        @NotNull UUID bookingBranchId,
        @NotBlank String destinationPincode,
        @Schema(description = "The specific Area of destinationPincode the operator picked, if any. "
                + "Resolves District/ODA off that exact pincode-area link rather than the pincode's legacy single area.")
        UUID destinationAreaId,
        @NotNull @DecimalMin(value = "0.001", message = "Weight must be greater than zero") BigDecimal chargeableWeight,
        @Schema(description = "A TBB Customer — when it has an ACTIVE pricing zone covering the "
                + "destination, freight is priced from that zone's rate card instead.")
        UUID businessCustomerId,
        @Schema(description = "Declared value — basis of the zone rate's FOV %. Used only with businessCustomerId.")
        @DecimalMin("0") BigDecimal declaredValue,
        @Schema(description = "Consignment Booking without a TBB customer: the Rate/KG typed by the desk. "
                + "Freight is this rate x weight; no District Level Freight row is needed (its ODA is used if one exists).")
        @DecimalMin(value = "0", inclusive = false) BigDecimal manualRatePerKg,
        @Schema(description = "Number of boxes. Prices a TBB customer charged per box (boxes x its box rate); "
                + "ignored for every other booking.")
        @Min(0) Integer numberOfPackages
) {
}
