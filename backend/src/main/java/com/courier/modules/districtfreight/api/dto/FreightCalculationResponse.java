package com.courier.modules.districtfreight.api.dto;

import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.domain.DistrictFreightLevel;
import com.courier.modules.districtfreight.domain.FreightRateSource;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(name = "FreightCalculationResponse", description = "District Level Freight's own breakdown for one booking")
public record FreightCalculationResponse(
        UUID matchedFreightId,
        UUID bookingBranchId, String bookingBranchCode, String bookingBranchName,
        UUID districtId, String districtCode, String districtName,
        String destinationPincode,
        @Schema(description = "The destination pincode/area's resolved city — shown at "
                + "booking instead of a Delivery Branch picker")
        String destinationCityName,
        BigDecimal chargeableWeight,
        String weightSlabLabel,
        BigDecimal ratePerKg,
        BigDecimal baseFreight,
        boolean odaApplicable,
        BigDecimal odaCharge,
        BigDecimal totalFreight,
        @Schema(description = "Set when a TBB Customer pricing zone priced this booking instead "
                + "of District Level Freight; weightSlabLabel then names the zone")
        String customerZoneName,
        @Schema(description = "Zone rate's docket + mathadi + pack + fuel + FOV — the minimum Other "
                + "Charges for the booking. Zero when District Level Freight priced it")
        BigDecimal customerExtraCharges,
        @Schema(description = "Which District Level Freight row priced this booking: the district's own "
                + "rate, or the destination state's fallback rate")
        DistrictFreightLevel rateLevel,
        @Schema(description = "Destination state name") String stateName,
        @Schema(description = "customerExtraCharges line by line (docket, mathadi, pack, fuel, FOV); "
                + "null when District Level Freight priced the booking")
        FreightCalculationResult.CustomerChargeBreakup customerCharges,
        @Schema(description = "Which rate table priced this booking: the branch's own (STATION_*), its "
                + "home district's District to District rate (DISTRICT_*), a customer zone, or a typed rate")
        FreightRateSource rateSource,
        @Schema(description = "The CP's home district name — set only when rateSource is DISTRICT_*")
        String fromDistrictName,
        @Schema(description = "Boxes charged — set only when rateSource is CUSTOMER_BOX or CP_BOX")
        Integer boxes,
        @Schema(description = "The customer's or CP's rate per box — set only when rateSource is CUSTOMER_BOX or CP_BOX")
        BigDecimal ratePerBox,
        @Schema(description = "True when a TBB customer's booking is priced by anyone but Company Admin: "
                + "the lookup still runs, but every rate and amount is null")
        boolean chargesHidden,
        @Schema(description = "Rate Not Setup: the TBB customer has no rate for this lane. Every amount is zero; "
                + "a TBB booking can still be saved and is priced automatically once the rate is added")
        boolean rateNotSet
) {

    /** This result with every rate and amount taken out; the matched district, city and ODA flag stay. */
    public FreightCalculationResponse withChargesHidden() {
        return new FreightCalculationResponse(matchedFreightId, bookingBranchId, bookingBranchCode, bookingBranchName,
                districtId, districtCode, districtName, destinationPincode, destinationCityName, chargeableWeight,
                weightSlabLabel, null, null, odaApplicable, null, null, customerZoneName, null, rateLevel, stateName,
                null, rateSource, fromDistrictName, boxes, null, true, rateNotSet);
    }
}
