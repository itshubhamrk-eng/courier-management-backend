package com.courier.modules.districtfreight.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The single freight-calculation entry point District Level Freight exposes — used by
 * both {@code DistrictLevelFreightController}'s live-preview endpoint and {@code
 * ShipmentServiceImpl}'s authoritative booking-time calculation, so the rate-card lookup
 * itself lives in exactly one place.
 *
 * <p>Calculation sequence: Destination Pincode -&gt; Pincode Coverage -&gt; Destination
 * District -&gt; From Station -&gt; District Level Freight Rate -&gt; Applicable Weight
 * Slab -&gt; Base Freight -&gt; ODA check -&gt; Total Freight. The COMPLETE weight prices
 * at exactly one slab's rate, never a progressive split across slabs.
 */
public interface FreightCalculationService {

    /**
     * @param bookingBranchId  the "From Station" — a company branch
     * @param destinationPincode the destination pincode typed/selected at booking
     * @param destinationAreaId the specific Area of that pincode the operator picked from
     *        its Area dropdown, if any — resolves District/ODA off that exact
     *        {@code master_pincode_areas} link instead of the pincode's single legacy
     *        {@code area_id}. Null falls back to the legacy pincode-wide resolution.
     * @param chargeableWeight the shipment's already-computed chargeable weight, in KG
     * @throws com.courier.shared.exception.BusinessRuleException weight is not positive,
     *         weight exceeds the configured maximum (2000 KG), the destination pincode is
     *         not on file / not serviceable / has no resolvable district, or no District
     *         Level Freight configuration exists for this From Station + District
     */
    default FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode,
                                               UUID destinationAreaId, BigDecimal chargeableWeight) {
        return calculate(bookingBranchId, destinationPincode, destinationAreaId, chargeableWeight, null, null);
    }

    /**
     * As above, for a booking made for a TBB Customer: when that customer has an ACTIVE
     * pricing zone covering the destination (city match beating whole-district), freight and
     * ODA come from the zone's rate card instead of District Level Freight, and the result
     * carries the zone's docket/mathadi/pack/fuel/FOV lines as {@code customerExtraCharges}.
     * A customer with no zone for that destination silently falls through to District Level
     * Freight; a zone that covers it but has no usable rate/slab fails with its own message.
     *
     * @param businessCustomerId null for an ordinary booking
     * @param declaredValue      basis of the zone rate's FOV %; null counts as zero
     */
    default FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode,
                                               UUID destinationAreaId, BigDecimal chargeableWeight,
                                               UUID businessCustomerId, BigDecimal declaredValue) {
        return calculate(bookingBranchId, destinationPincode, destinationAreaId, chargeableWeight,
                businessCustomerId, declaredValue, null);
    }

    /**
     * As above, with the booking's number of boxes. A TBB customer charged per box is priced
     * {@code numberOfPackages x} its box rate to the destination district (plus that rate's
     * ODA), never from zones or District Level Freight; weight does not change the price. It
     * is refused when the box count is missing or below one, or when the customer has no
     * ACTIVE box rate for the district. A booking with no TBB customer at a per-box CP is priced
     * the same way from the CP's box rate. Every other booking ignores {@code numberOfPackages}.
     *
     * @param numberOfPackages the booking's box count; callers pricing an existing shipment
     *        pass its stored (or edited) count
     */
    FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode, UUID destinationAreaId,
                                        BigDecimal chargeableWeight, UUID businessCustomerId,
                                        BigDecimal declaredValue, Integer numberOfPackages);

    /**
     * Freight at a Rate/KG the desk typed (Consignment Booking with no TBB customer): the same
     * branch and destination checks, the destination's district / city / ODA, but no District
     * Level Freight rate is required — if the lane has one, only its ODA charge is used. A per-box
     * CP has no Rate/KG: the typed one is ignored and its CP box rate prices {@code numberOfPackages}.
     */
    FreightCalculationResult calculateManual(UUID bookingBranchId, String destinationPincode, UUID destinationAreaId,
                                             BigDecimal chargeableWeight, BigDecimal ratePerKg,
                                             Integer numberOfPackages);

    /**
     * "Rate Not Setup": the destination of a TBB booking whose customer has no rate for the lane
     * (the calculation above threw {@link com.courier.shared.exception.CustomerRateNotSetException}),
     * with every charge zero and {@code rateSource} {@code RATE_NOT_SET}. Same branch and pincode
     * lookups, no rate of any kind consulted.
     */
    FreightCalculationResult unpriced(UUID bookingBranchId, String destinationPincode, UUID destinationAreaId,
                                      BigDecimal chargeableWeight, Integer numberOfPackages);
}
