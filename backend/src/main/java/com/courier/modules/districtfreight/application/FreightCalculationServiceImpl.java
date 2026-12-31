package com.courier.modules.districtfreight.application;

import com.courier.modules.company.domain.BranchRateLevel;
import com.courier.modules.company.domain.BranchRateType;
import com.courier.modules.customerpricing.application.PricingZoneService;
import com.courier.modules.customerpricing.application.PricingZoneView;
import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.CpBoxRate;
import com.courier.modules.districtfreight.domain.CpBoxRateRepository;
import com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort;
import com.courier.modules.districtfreight.domain.DistrictFreightLevel;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLevelFreight;
import com.courier.modules.districtfreight.domain.DistrictLevelFreightRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.modules.districtfreight.domain.FreightRateSource;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.CustomerRateNotSetException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Freight calculation for Shipment Booking, backed entirely by District Level Freight's
 * own rate setup ({@link DistrictLevelFreightRepository}). One class, two callers —
 * {@code DistrictLevelFreightController}'s live-preview endpoint and {@code
 * ShipmentServiceImpl}'s authoritative booking-time call — so the rate-card lookup never
 * gets duplicated between a "preview" and a "real" implementation.
 *
 * <p>Sequence: Destination Pincode -&gt; {@link PincodeCoverageLookupPort} -&gt;
 * Destination District -&gt; From Station ({@link BranchLookupPort}) -&gt; {@link
 * DistrictLevelFreightRepository#findByCompanyIdAndBranchIdAndDistrictId} -&gt; {@link
 * DistrictLevelFreight#matchWeightSlab} -&gt; Base Freight -&gt; ODA check -&gt; Total
 * Freight. A CP on the District rate level with no rate of its own falls back to its home
 * district's District to District rate ({@link #findRate}). A per-box CP skips all of that: with
 * no TBB customer picked it is priced only from its CP box rate ({@link #priceFromCpBoxRate}). Every failure throws {@link BusinessRuleException} with a message fit to show
 * the booking clerk directly — never a silent fallback to some other freight source.
 */
@Service
@RequiredArgsConstructor
public class FreightCalculationServiceImpl implements FreightCalculationService {

    private static final int MONEY_SCALE = 2;
    private static final String READ = "isAuthenticated()";

    private final DistrictLevelFreightRepository repository;
    private final BranchLookupPort branchLookup;
    private final PincodeCoverageLookupPort coverageLookup;
    private final PricingZoneService zoneService;
    private final ZoneRateService zoneRateService;
    private final DistrictToDistrictFreightRepository d2dRepository;
    private final CustomerBoxRateLookupPort boxRates;
    private final DistrictLookupPort districtLookup;
    private final CpBoxRateRepository cpBoxRates;

    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize(READ)
    public FreightCalculationResult calculate(UUID bookingBranchId, String destinationPincode,
                                               UUID destinationAreaId, BigDecimal chargeableWeight,
                                               UUID businessCustomerId, BigDecimal declaredValue,
                                               Integer numberOfPackages) {
        UUID companyId = requireCompany();

        if (bookingBranchId == null) {
            throw new BusinessRuleException("A From Station (booking branch) is required to calculate freight.");
        }
        if (destinationPincode == null || destinationPincode.isBlank()) {
            throw new BusinessRuleException("A destination pincode is required to calculate freight.");
        }
        if (chargeableWeight == null || chargeableWeight.signum() <= 0) {
            throw new BusinessRuleException("Shipment weight must be greater than zero to calculate freight.");
        }

        BranchLookupPort.BranchRef branch = branchLookup.findBranch(bookingBranchId, companyId)
                .orElseThrow(() -> new BusinessRuleException("No such booking branch: " + bookingBranchId));
        if (!branch.active()) {
            throw new BusinessRuleException(
                    "Branch %s is inactive and cannot be used as a From Station.".formatted(branch.branchCode()));
        }

        PincodeCoverageLookupPort.CoverageRef coverage = (destinationAreaId == null
                ? coverageLookup.findByPincode(destinationPincode)
                : coverageLookup.findByPincodeAndArea(destinationPincode, destinationAreaId))
                .orElseThrow(() -> new BusinessRuleException(
                        "Pincode %s is not on file or has no resolvable district — cannot calculate freight."
                                .formatted(destinationPincode)));
        if (!coverage.serviceable()) {
            throw new BusinessRuleException(
                    "Pincode %s is not serviceable.".formatted(coverage.pincodeCode()));
        }
        if (!coverage.districtActive()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a destination.".formatted(coverage.districtCode()));
        }

        if (businessCustomerId != null) {
            Optional<String> perBoxCustomer = boxRates.perBoxCustomerName(companyId, businessCustomerId);
            if (perBoxCustomer.isPresent()) {
                return priceFromBoxRate(companyId, businessCustomerId, perBoxCustomer.get(), branch, coverage,
                        chargeableWeight, numberOfPackages);
            }
            FreightCalculationResult zonePriced = priceFromCustomerZone(businessCustomerId, branch, coverage,
                    chargeableWeight, declaredValue);
            if (zonePriced != null) {
                return zonePriced;
            }
            // A TBB customer is priced only from its own rate card: no zone for this
            // destination means no rate, never the walk-in District Level Freight.
            throw new CustomerRateNotSetException(("Customer rate not set up for %1$s. None of this customer's "
                    + "pricing zones covers %1$s. Add %1$s to one of its zones under TBB Customer > Pricing Zone, "
                    + "and make sure that zone has a rate.").formatted(coverage.districtName()));
        }

        if (branch.rateType() == BranchRateType.PER_BOX) {
            return priceFromCpBoxRate(companyId, branch, coverage, chargeableWeight, numberOfPackages);
        }

        PricedRow freight = findRate(companyId, branch, coverage)
                .orElseThrow(() -> new BusinessRuleException(
                        "No District Level Freight configuration exists for %s -> %s%s. "
                                .formatted(branch.branchCode(), coverage.districtName(),
                                        coverage.stateName() == null ? ""
                                                : " or its state " + coverage.stateName())
                                + "Set one up under District Level Freight before booking this lane."));

        DistrictLevelFreight.SlabMatch slab = freight.slabs().apply(chargeableWeight)
                .orElseThrow(() -> new BusinessRuleException(
                        "Weight %s KG is outside the configured 1-2000 KG range for %s -> %s."
                                .formatted(chargeableWeight.toPlainString(), branch.branchCode(),
                                        coverage.districtName())));

        BigDecimal baseFreight = chargeableWeight.multiply(slab.ratePerKg())
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        boolean odaApplies = freight.odaApplicable() && coverage.odaApplicable();
        BigDecimal odaCharge = odaApplies
                ? freight.odaCharge().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalFreight = baseFreight.add(odaCharge);

        return new FreightCalculationResult(freight.id(), branch.branchId(), branch.branchCode(),
                branch.branchName(), coverage.districtId(), coverage.districtCode(), coverage.districtName(),
                coverage.pincodeId(), coverage.pincodeCode(), coverage.cityName(), chargeableWeight, slab.label(),
                slab.ratePerKg(), baseFreight, odaApplies, odaCharge, totalFreight, null, BigDecimal.ZERO,
                freight.level(), coverage.stateName(), null, freight.source());
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    @PreAuthorize(READ)
    public FreightCalculationResult unpriced(UUID bookingBranchId, String destinationPincode, UUID destinationAreaId,
                                             BigDecimal chargeableWeight, Integer numberOfPackages) {
        UUID companyId = requireCompany();
        if (bookingBranchId == null) {
            throw new BusinessRuleException("A From Station (booking branch) is required to calculate freight.");
        }
        if (destinationPincode == null || destinationPincode.isBlank()) {
            throw new BusinessRuleException("A destination pincode is required to calculate freight.");
        }
        BranchLookupPort.BranchRef branch = branchLookup.findBranch(bookingBranchId, companyId)
                .orElseThrow(() -> new BusinessRuleException("No such booking branch: " + bookingBranchId));
        PincodeCoverageLookupPort.CoverageRef coverage = (destinationAreaId == null
                ? coverageLookup.findByPincode(destinationPincode)
                : coverageLookup.findByPincodeAndArea(destinationPincode, destinationAreaId))
                .orElseThrow(() -> new BusinessRuleException(
                        "Pincode %s is not on file or has no resolvable district — cannot calculate freight."
                                .formatted(destinationPincode)));
        BigDecimal zero = BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), chargeableWeight, "Rate not set up", null, zero,
                false, zero, zero, null, zero, DistrictFreightLevel.DISTRICT, coverage.stateName(), null,
                FreightRateSource.RATE_NOT_SET, numberOfPackages, null);
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public FreightCalculationResult calculateManual(UUID bookingBranchId, String destinationPincode,
                                                    UUID destinationAreaId, BigDecimal chargeableWeight,
                                                    BigDecimal ratePerKg, Integer numberOfPackages) {
        UUID companyId = requireCompany();
        if (ratePerKg == null || ratePerKg.signum() <= 0) {
            throw new BusinessRuleException("Enter the Rate/KG for this booking.");
        }
        if (bookingBranchId == null) {
            throw new BusinessRuleException("A From Station (booking branch) is required to calculate freight.");
        }
        if (destinationPincode == null || destinationPincode.isBlank()) {
            throw new BusinessRuleException("A destination pincode is required to calculate freight.");
        }
        if (chargeableWeight == null || chargeableWeight.signum() <= 0) {
            throw new BusinessRuleException("Shipment weight must be greater than zero to calculate freight.");
        }
        BranchLookupPort.BranchRef branch = branchLookup.findBranch(bookingBranchId, companyId)
                .orElseThrow(() -> new BusinessRuleException("No such booking branch: " + bookingBranchId));
        if (!branch.active()) {
            throw new BusinessRuleException(
                    "Branch %s is inactive and cannot be used as a From Station.".formatted(branch.branchCode()));
        }
        PincodeCoverageLookupPort.CoverageRef coverage = (destinationAreaId == null
                ? coverageLookup.findByPincode(destinationPincode)
                : coverageLookup.findByPincodeAndArea(destinationPincode, destinationAreaId))
                .orElseThrow(() -> new BusinessRuleException(
                        "Pincode %s is not on file or has no resolvable district — cannot calculate freight."
                                .formatted(destinationPincode)));
        if (!coverage.serviceable()) {
            throw new BusinessRuleException("Pincode %s is not serviceable.".formatted(coverage.pincodeCode()));
        }
        // A per-box CP has no Rate/KG, so the typed one is ignored.
        if (branch.rateType() == BranchRateType.PER_BOX) {
            return priceFromCpBoxRate(companyId, branch, coverage, chargeableWeight, numberOfPackages);
        }
        // The lane's ODA charge still applies when the lane is set up; its rate does not.
        Optional<PricedRow> lane = findRate(companyId, branch, coverage);
        boolean odaApplies = lane.map(PricedRow::odaApplicable).orElse(false) && coverage.odaApplicable();
        BigDecimal odaCharge = odaApplies
                ? lane.get().odaCharge().setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal rate = ratePerKg.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal baseFreight = chargeableWeight.multiply(rate).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), chargeableWeight, "Manual rate", rate, baseFreight,
                odaApplies, odaCharge, baseFreight.add(odaCharge), null, BigDecimal.ZERO,
                lane.map(PricedRow::level).orElse(null), coverage.stateName(), null, FreightRateSource.MANUAL);
    }

    /** A matched rate row, from either table. */
    private record PricedRow(UUID id, DistrictFreightLevel level, FreightRateSource source,
                             Function<BigDecimal, Optional<DistrictLevelFreight.SlabMatch>> slabs,
                             boolean odaApplicable, BigDecimal odaCharge) {
    }

    /**
     * The booking branch's own District Level Freight (district, then state) always wins. Only
     * when it has neither, a CP on the District rate level with a home district is priced from
     * that district's District to District rate (district, then state). A missing or
     * deactivated row falls through to the next step.
     */
    private Optional<PricedRow> findRate(UUID companyId, BranchLookupPort.BranchRef branch,
                                         PincodeCoverageLookupPort.CoverageRef coverage) {
        Optional<PricedRow> own = repository
                .findByCompanyIdAndBranchIdAndDistrictId(companyId, branch.branchId(), coverage.districtId())
                .filter(row -> row.getStatus() == DistrictFreightStatus.ACTIVE)
                .or(() -> coverage.stateId() == null ? Optional.empty()
                        : repository.findByCompanyIdAndBranchIdAndStateId(companyId, branch.branchId(),
                                        coverage.stateId())
                                .filter(row -> row.getStatus() == DistrictFreightStatus.ACTIVE))
                .map(row -> new PricedRow(row.getId(), row.level(),
                        row.level() == DistrictFreightLevel.STATE
                                ? FreightRateSource.STATION_STATE : FreightRateSource.STATION_DISTRICT,
                        row::matchWeightSlab, row.isOdaApplicable(), row.getOdaCharge()));

        UUID homeDistrictId = branch.homeDistrictId();
        if (own.isPresent() || !"CP".equals(branch.branchType())
                || branch.rateLevel() != BranchRateLevel.DISTRICT || homeDistrictId == null) {
            return own;
        }
        return d2dRepository
                .findByCompanyIdAndFromDistrictIdAndToDistrictId(companyId, homeDistrictId, coverage.districtId())
                .filter(row -> row.getStatus() == DistrictFreightStatus.ACTIVE)
                .or(() -> coverage.stateId() == null ? Optional.empty()
                        : d2dRepository.findByCompanyIdAndFromDistrictIdAndToStateId(companyId, homeDistrictId,
                                        coverage.stateId())
                                .filter(row -> row.getStatus() == DistrictFreightStatus.ACTIVE))
                .map(row -> new PricedRow(row.getId(), row.level(),
                        row.level() == DistrictFreightLevel.STATE
                                ? FreightRateSource.DISTRICT_STATE : FreightRateSource.DISTRICT_DISTRICT,
                        row::matchWeightSlab, row.isOdaApplicable(), row.getOdaCharge()));
    }

    /** A per-box customer: boxes x its box rate from the booking branch's district to the destination
     *  district, plus that rate's ODA when the destination is ODA too. No box rate means no price — never
     *  zones or lanes. */
    private FreightCalculationResult priceFromBoxRate(UUID companyId, UUID customerId, String customerName,
                                                      BranchLookupPort.BranchRef branch,
                                                      PincodeCoverageLookupPort.CoverageRef coverage,
                                                      BigDecimal chargeableWeight, Integer numberOfPackages) {
        requireBoxes(numberOfPackages);
        FromDistrict from = fromDistrict(branch);
        CustomerBoxRateLookupPort.BoxRateRef rate = boxRates
                .findActive(companyId, customerId, from.districtId(), coverage.districtId())
                .orElseThrow(() -> new CustomerRateNotSetException(
                        "No box rate for %s from %s to %s. Add it under Customer Box Rates before booking."
                                .formatted(customerName, from.name(), coverage.districtName())));
        return boxResult(rate.id(), rate.ratePerBox(), rate.odaApplicable(), rate.odaCharge(),
                FreightRateSource.CUSTOMER_BOX, branch, coverage, chargeableWeight, numberOfPackages);
    }

    /** A per-box CP with no TBB customer: boxes x its box rate to the destination district, plus
     *  that rate's ODA when the destination is ODA too. No box rate means no price — never
     *  District Level Freight or the home district's rate. */
    private FreightCalculationResult priceFromCpBoxRate(UUID companyId, BranchLookupPort.BranchRef branch,
                                                        PincodeCoverageLookupPort.CoverageRef coverage,
                                                        BigDecimal chargeableWeight, Integer numberOfPackages) {
        requireBoxes(numberOfPackages);
        CpBoxRate rate = cpBoxRates.findActive(companyId, branch.branchId(), coverage.districtId())
                .orElseThrow(() -> new BusinessRuleException(
                        "No box rate for CP %s to %s. Add it under CP Box Rates before booking."
                                .formatted(branch.branchCode(), coverage.districtName())));
        return boxResult(rate.getId(), rate.getRatePerBox(), rate.isOdaApplicable(), rate.getOdaCharge(),
                FreightRateSource.CP_BOX, branch, coverage, chargeableWeight, numberOfPackages);
    }

    private static void requireBoxes(Integer numberOfPackages) {
        if (numberOfPackages == null || numberOfPackages < 1) {
            throw new BusinessRuleException("Enter the number of boxes.");
        }
    }

    private static FreightCalculationResult boxResult(UUID rateId, BigDecimal ratePerBox, boolean rowOdaApplicable,
                                                      BigDecimal rowOdaCharge, FreightRateSource source,
                                                      BranchLookupPort.BranchRef branch,
                                                      PincodeCoverageLookupPort.CoverageRef coverage,
                                                      BigDecimal chargeableWeight, int numberOfPackages) {
        BigDecimal baseFreight = ratePerBox.multiply(BigDecimal.valueOf(numberOfPackages))
                .setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        boolean odaApplies = rowOdaApplicable && coverage.odaApplicable();
        BigDecimal odaCharge = odaApplies
                ? rowOdaCharge.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        String label = "%d %s x ₹%s".formatted(numberOfPackages, numberOfPackages == 1 ? "box" : "boxes",
                ratePerBox.stripTrailingZeros().toPlainString());
        return new FreightCalculationResult(rateId, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), chargeableWeight, label, null, baseFreight,
                odaApplies, odaCharge, baseFreight.add(odaCharge), null, BigDecimal.ZERO,
                DistrictFreightLevel.DISTRICT, coverage.stateName(), null, source, numberOfPackages, ratePerBox);
    }

    private record FromDistrict(UUID districtId, String name) {
    }

    /** The booking branch's district: its home district when it is on the District rate level, else
     *  the district of its pincode. A branch moved back to Self keeps its old home district. */
    private FromDistrict fromDistrict(BranchLookupPort.BranchRef branch) {
        if (branch.rateLevel() == BranchRateLevel.DISTRICT && branch.homeDistrictId() != null) {
            String name = districtLookup.findDistrict(branch.homeDistrictId())
                    .map(DistrictLookupPort.DistrictRef::name)
                    .orElse(branch.homeDistrictId().toString());
            return new FromDistrict(branch.homeDistrictId(), name);
        }
        return Optional.ofNullable(branch.postalCode())
                .filter(code -> !code.isBlank())
                .flatMap(code -> coverageLookup.findByPincode(code.trim()))
                .filter(pin -> pin.districtId() != null)
                .map(pin -> new FromDistrict(pin.districtId(), pin.districtName()))
                .orElseThrow(() -> new BusinessRuleException(
                        ("Branch %s has no district. Set its home district or a pincode that is on file "
                                + "before booking per-box customers.").formatted(branch.branchCode())));
    }

    /** The customer's zone rate card for this destination, or null when no ACTIVE zone of
     *  theirs covers it (the caller then refuses with "Customer rate not set up"). */
    private FreightCalculationResult priceFromCustomerZone(UUID customerId, BranchLookupPort.BranchRef branch,
                                                           PincodeCoverageLookupPort.CoverageRef coverage,
                                                           BigDecimal chargeableWeight, BigDecimal declaredValue) {
        PricingZoneView zone = zoneService.resolve(customerId, coverage.districtId(), coverage.cityId())
                .orElse(null);
        if (zone == null) {
            return null;
        }
        ZoneRateService.Quote quote = zoneRateService.calculate(new ZoneRateService.QuoteCommand(
                customerId, coverage.districtId(), coverage.cityId(), chargeableWeight, declaredValue,
                coverage.odaApplicable(), null));
        BigDecimal oda = quote.odaCharge().setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal extras = quote.docketCharge().add(quote.mathadiCharge()).add(quote.packCharge())
                .add(quote.fuelSurcharge()).add(quote.fovCharge()).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        FreightCalculationResult.CustomerChargeBreakup lines = new FreightCalculationResult.CustomerChargeBreakup(
                money(quote.docketCharge()), money(quote.mathadiCharge()), money(quote.packCharge()),
                money(quote.fuelSurcharge()), money(quote.fovCharge()));
        return new FreightCalculationResult(null, branch.branchId(), branch.branchCode(), branch.branchName(),
                coverage.districtId(), coverage.districtCode(), coverage.districtName(), coverage.pincodeId(),
                coverage.pincodeCode(), coverage.cityName(), quote.chargeableWeight(),
                "Zone " + quote.zoneName(), quote.ratePerKg(), quote.freight(), coverage.odaApplicable()
                && oda.signum() > 0, oda, quote.freight().add(oda), quote.zoneName(), extras,
                DistrictFreightLevel.DISTRICT, null, lines,
                FreightRateSource.CUSTOMER_ZONE);
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Freight calculation must be performed by "
                        + "a user of that company."));
    }
}
