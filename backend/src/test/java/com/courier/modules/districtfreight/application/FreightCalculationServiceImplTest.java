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
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.modules.districtfreight.domain.FreightRateSource;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Mirrors {@code DistrictLevelFreightServiceImplTest}'s own fixture shape — same
 *  ICHALKARANJI -&gt; PUNE lane the brief's own worked examples use. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FreightCalculationServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID DISTRICT = UUID.randomUUID();
    private static final UUID PINCODE = UUID.randomUUID();
    private static final String DESTINATION_PINCODE = "411001";

    @Mock private DistrictLevelFreightRepository repository;
    @Mock private BranchLookupPort branchLookup;
    @Mock private PincodeCoverageLookupPort coverageLookup;
    @Mock private PricingZoneService zoneService;
    @Mock private ZoneRateService zoneRateService;
    @Mock private DistrictToDistrictFreightRepository d2dRepository;
    @Mock private CustomerBoxRateLookupPort boxRates;
    @Mock private DistrictLookupPort districtLookup;
    @Mock private CpBoxRateRepository cpBoxRates;

    private FreightCalculationServiceImpl service;

    private static final BranchLookupPort.BranchRef ACTIVE_BRANCH =
            new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", true,
                    "BRANCH", BranchRateLevel.SELF, null);
    private static final PincodeCoverageLookupPort.CoverageRef SERVICEABLE_NON_ODA =
            new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, false,
                    DISTRICT, "PUNE", "Pune", true, "Pune", null);
    private static final PincodeCoverageLookupPort.CoverageRef SERVICEABLE_ODA =
            new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, true,
                    DISTRICT, "PUNE", "Pune", true, "Pune", null);

    @BeforeEach
    void setUp() {
        service = new FreightCalculationServiceImpl(repository, branchLookup, coverageLookup,
                zoneService, zoneRateService, d2dRepository, boxRates, districtLookup,
                cpBoxRates);
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "ops@test.com", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY))).thenReturn(Optional.of(ACTIVE_BRANCH));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private DistrictLevelFreight row() {
        DistrictLevelFreight f = new DistrictLevelFreight();
        f.setId(UUID.randomUUID());
        f.setBranchId(BRANCH);
        f.setDistrictId(DISTRICT);
        f.setRate1To15(new BigDecimal("10.00"));
        f.setRate16To50(new BigDecimal("8.50"));
        f.setRate51To100(new BigDecimal("8.00"));
        f.setRate101To1000(new BigDecimal("7.50"));
        f.setRate1001To1500(new BigDecimal("6.00"));
        f.setRate1501To2000(new BigDecimal("6.00"));
        f.setOdaApplicable(true);
        f.setOdaCharge(new BigDecimal("250.00"));
        f.setStatus(DistrictFreightStatus.ACTIVE);
        return f;
    }

    @Test
    @DisplayName("ICHALKARANJI -> PUNE, 20 KG -> the 16-50 KG slab's rate, base freight 170.00 before ODA")
    void workedExample20Kg() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.weightSlabLabel()).isEqualTo("16-50 KG");
        assertThat(result.ratePerKg()).isEqualByComparingTo("8.50");
        assertThat(result.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(result.totalFreight()).isEqualByComparingTo("170.00");
    }

    @Test
    @DisplayName("a chosen destination Area routes through findByPincodeAndArea instead of "
            + "the pincode's legacy single area — resolves District/ODA off that exact link")
    void destinationAreaRoutesThroughAreaSpecificCoverageLookup() {
        UUID areaId = UUID.randomUUID();
        when(coverageLookup.findByPincodeAndArea(DESTINATION_PINCODE, areaId))
                .thenReturn(Optional.of(SERVICEABLE_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, areaId, new BigDecimal("20"));

        assertThat(result.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(result.odaApplicable()).isTrue();
        verify(coverageLookup, never()).findByPincode(any());
    }

    @Test
    @DisplayName("ICHALKARANJI -> PUNE, 60 KG -> the 51-100 KG slab's rate, base freight 480.00")
    void workedExample60Kg() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("60"));

        assertThat(result.weightSlabLabel()).isEqualTo("51-100 KG");
        assertThat(result.baseFreight()).isEqualByComparingTo("480.00");
    }

    @ParameterizedTest(name = "{0} KG matches slab {1} at rate {2}")
    @DisplayName("every slab boundary from 1 to 2000 KG matches its own slab, never a progressive split")
    @CsvSource({
            "1, 1-15 KG, 10.00",
            "15, 1-15 KG, 10.00",
            "16, 16-50 KG, 8.50",
            "50, 16-50 KG, 8.50",
            "51, 51-100 KG, 8.00",
            "100, 51-100 KG, 8.00",
            "101, 101-1000 KG, 7.50",
            "1000, 101-1000 KG, 7.50",
            "1001, 1001-1500 KG, 6.00",
            "2000, 1501-2000 KG, 6.00"
    })
    void everyBoundaryWeightMatchesOneSlab(String weight, String slabLabel, String ratePerKg) {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal(weight));

        assertThat(result.weightSlabLabel()).isEqualTo(slabLabel);
        assertThat(result.ratePerKg()).isEqualByComparingTo(ratePerKg);
        assertThat(result.baseFreight())
                .isEqualByComparingTo(new BigDecimal(weight).multiply(new BigDecimal(ratePerKg)));
    }

    @Test
    @DisplayName("2001 KG (past the configured maximum) is rejected, not floored to the highest slab")
    void aboveMaximumWeightRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("2001")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside the configured");
    }

    @Test
    @DisplayName("zero weight is rejected before any lookup runs")
    void zeroWeightRejected() {
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, BigDecimal.ZERO))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
    }

    @Test
    @DisplayName("negative weight is rejected before any lookup runs")
    void negativeWeightRejected() {
        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("-5")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
    }

    @Test
    @DisplayName("an ODA destination adds the row's own configured ODA charge, never a hardcoded 250")
    void odaDestinationAddsConfiguredCharge() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        DistrictLevelFreight configured = row();
        configured.setOdaCharge(new BigDecimal("375.50"));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(configured));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isTrue();
        assertThat(result.odaCharge()).isEqualByComparingTo("375.50");
        assertThat(result.totalFreight()).isEqualByComparingTo(result.baseFreight().add(new BigDecimal("375.50")));
    }

    @Test
    @DisplayName("a non-ODA destination adds no ODA charge even though the row allows ODA")
    void nonOdaDestinationAddsNoCharge() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(result.totalFreight()).isEqualByComparingTo(result.baseFreight());
    }

    @Test
    @DisplayName("the row's own odaApplicable=false wins even when the destination itself is ODA")
    void rowOdaDisabledWinsOverDestinationOda() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        DistrictLevelFreight configured = row();
        configured.setOdaApplicable(false);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(configured));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isFalse();
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("manual Rate/KG prices a lane with no District Level Freight row: rate x weight, no ODA")
    void manualRateNeedsNoConfiguration() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.empty());

        FreightCalculationResult result = service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("15"), new BigDecimal("12.5"), null);

        assertThat(result.weightSlabLabel()).isEqualTo("Manual rate");
        assertThat(result.ratePerKg()).isEqualByComparingTo("12.50");
        assertThat(result.baseFreight()).isEqualByComparingTo("187.50");
        assertThat(result.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(result.destinationCityName()).isEqualTo("Pune");
    }

    @Test
    @DisplayName("manual Rate/KG ignores the lane's own rate but keeps its ODA charge")
    void manualRateKeepsLaneOda() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult result = service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("20"), new BigDecimal("5"), null);

        assertThat(result.baseFreight()).isEqualByComparingTo("100.00");
        assertThat(result.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(result.totalFreight()).isEqualByComparingTo("350.00");
    }

    @Test
    @DisplayName("manual Rate/KG must be greater than zero")
    void manualRateMustBePositive() {
        assertThatThrownBy(() -> service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("15"), BigDecimal.ZERO, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Rate/KG");
    }

    @Test
    @DisplayName("no District Level Freight configuration for this From Station + District is a clear, blocking error")
    void missingConfigurationRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");
    }

    @Test
    @DisplayName("an INACTIVE configuration row is treated the same as no configuration at all")
    void inactiveConfigurationRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        DistrictLevelFreight inactive = row();
        inactive.setStatus(DistrictFreightStatus.INACTIVE);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No District Level Freight configuration exists");
    }

    @Test
    @DisplayName("a pincode not on file / with no resolvable district is a clear, blocking error")
    void unresolvableDestinationRejected() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not on file");
    }

    @Test
    @DisplayName("a not-serviceable pincode is rejected even though it resolves to a district")
    void notServiceableDestinationRejected() {
        PincodeCoverageLookupPort.CoverageRef notServiceable =
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, false, false,
                        DISTRICT, "PUNE", "Pune", true, "Pune", null);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(notServiceable));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not serviceable");
    }

    @Test
    @DisplayName("the pincode's own coverage record picks a single correct district even when other "
            + "pincodes/areas exist in the same city, since the lookup is keyed by the exact pincode")
    void correctDistrictSelectedFromCoverage() {
        UUID otherDistrict = UUID.randomUUID();
        PincodeCoverageLookupPort.CoverageRef thisPincode =
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, false,
                        DISTRICT, "PUNE", "Pune", true, "Pune", null);
        // A different pincode elsewhere resolving to a different district must never be consulted —
        // findByPincode is only ever stubbed for DESTINATION_PINCODE, so any lookup by another code
        // would return an unstubbed (empty) result and fail this test with a different exception.
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(thisPincode));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, otherDistrict))
                .thenReturn(Optional.empty());

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.districtId()).isEqualTo(DISTRICT);
        assertThat(result.districtCode()).isEqualTo("PUNE");
    }

    @Test
    @DisplayName("an inactive booking branch is refused as a From Station")
    void inactiveBranchRejected() {
        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY)))
                .thenReturn(Optional.of(new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", false,
                    "BRANCH", BranchRateLevel.SELF, null)));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("inactive");
    }

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID CITY = UUID.randomUUID();

    private PincodeCoverageLookupPort.CoverageRef withCity() {
        return new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, true,
                DISTRICT, "PUNE", "Pune", true, "Pune", CITY);
    }

    @Test
    @DisplayName("a TBB customer whose zone covers the destination is priced from the zone rate card, not District Level Freight")
    void customerZonePricesFreight() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                new BigDecimal("50.00"), new BigDecimal("30.00"), new BigDecimal("10.00"), new BigDecimal("80.00"),
                new BigDecimal("12.00"), new BigDecimal("5.00"), new BigDecimal("307.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, new BigDecimal("1000"));

        assertThat(r.customerZoneName()).isEqualTo("Zone A");
        assertThat(r.ratePerKg()).isEqualByComparingTo("6.00");
        assertThat(r.baseFreight()).isEqualByComparingTo("120.00");
        assertThat(r.odaCharge()).isEqualByComparingTo("80.00");
        assertThat(r.customerExtraCharges()).isEqualByComparingTo("107.00");
        // Each line on its own too, for booking screens that show them as separate rows.
        assertThat(r.customerCharges().docketCharge()).isEqualByComparingTo("50.00");
        assertThat(r.customerCharges().mathadiCharge()).isEqualByComparingTo("30.00");
        assertThat(r.customerCharges().packCharge()).isEqualByComparingTo("10.00");
        assertThat(r.customerCharges().fuelSurcharge()).isEqualByComparingTo("12.00");
        assertThat(r.customerCharges().fovCharge()).isEqualByComparingTo("5.00");
        verify(repository, never()).findByCompanyIdAndBranchIdAndDistrictId(any(), any(), any());
    }

    @Test
    @DisplayName("a TBB customer with no zone for the destination gets 'Customer rate not set up', not the district rate")
    void customerWithoutZoneIsRefused() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null))
                .isInstanceOf(com.courier.shared.exception.CustomerRateNotSetException.class)
                .hasMessage("Customer rate not set up for Pune. None of this customer's pricing zones "
                        + "covers Pune. Add Pune to one of its zones under TBB Customer > Pricing Zone, "
                        + "and make sure that zone has a rate.");
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("an ordinary booking never consults customer zones")
    void ordinaryBookingSkipsZones() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        org.mockito.Mockito.verifyNoInteractions(zoneService, zoneRateService);
    }

    // ------------------------------------------------------------ state-level fallback

    private static final UUID STATE = UUID.randomUUID();

    private PincodeCoverageLookupPort.CoverageRef inState(boolean oda) {
        return new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, oda,
                DISTRICT, "PUNE", "Pune", true, "Pune", null, STATE, "Maharashtra", true);
    }

    /** A state-level row whose 16-50 KG rate (5.00) differs from the district row's (8.50). */
    private DistrictLevelFreight stateRow() {
        DistrictLevelFreight f = row();
        f.setDistrictId(null);
        f.setStateId(STATE);
        f.setRate16To50(new BigDecimal("5.00"));
        return f;
    }

    @Test
    @DisplayName("state: a district row wins over a state row for the same lane")
    void districtRowWinsOverStateRow() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(false)));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(stateRow()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.rateLevel()).isEqualTo(DistrictFreightLevel.DISTRICT);
        assertThat(result.ratePerKg()).isEqualByComparingTo("8.50");
    }

    @Test
    @DisplayName("state: with no district row, the state row prices the booking and says so")
    void fallsBackToStateRow() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(false)));
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(stateRow()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.rateLevel()).isEqualTo(DistrictFreightLevel.STATE);
        assertThat(result.stateName()).isEqualTo("Maharashtra");
        assertThat(result.ratePerKg()).isEqualByComparingTo("5.00");
        assertThat(result.baseFreight()).isEqualByComparingTo("100.00");
        assertThat(result.districtName()).isEqualTo("Pune");
    }

    @Test
    @DisplayName("state: an INACTIVE district row is treated as not set up, so the state row applies")
    void inactiveDistrictRowFallsThroughToState() {
        DistrictLevelFreight inactive = row();
        inactive.setStatus(DistrictFreightStatus.INACTIVE);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(false)));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(inactive));
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(stateRow()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.rateLevel()).isEqualTo(DistrictFreightLevel.STATE);
    }

    @Test
    @DisplayName("state: neither a district nor a state row refuses, naming the branch, district and state")
    void neitherRowRefuses() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(false)));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("ICHALKARANJI -> Pune")
                .hasMessageContaining("or its state Maharashtra");
    }

    @Test
    @DisplayName("state: an INACTIVE state row does not price the booking")
    void inactiveStateRowIgnored() {
        DistrictLevelFreight inactive = stateRow();
        inactive.setStatus(DistrictFreightStatus.INACTIVE);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(false)));
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20")))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("state: ODA on a state row follows the pincode's ODA flag, like a district row")
    void stateRowOdaFollowsPincode() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(true)));
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(stateRow()));

        FreightCalculationResult result = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));

        assertThat(result.odaApplicable()).isTrue();
        assertThat(result.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(result.totalFreight()).isEqualByComparingTo("350.00");
    }

    // ------------------------------------------------------------ district to district fallback

    private static final UUID HOME_DISTRICT = UUID.randomUUID();

    private void bookFrom(String branchType, BranchRateLevel rateLevel, UUID homeDistrictId) {
        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY))).thenReturn(Optional.of(
                new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", true,
                        branchType, rateLevel, homeDistrictId)));
    }

    private void bookFromDistrictCp() {
        bookFrom("CP", BranchRateLevel.DISTRICT, HOME_DISTRICT);
    }

    /** A district-to-district row whose 16-50 KG rate (7.00) differs from the own rows'. */
    private DistrictToDistrictFreight d2dRow() {
        DistrictToDistrictFreight f = new DistrictToDistrictFreight();
        f.setId(UUID.randomUUID());
        f.setFromDistrictId(HOME_DISTRICT);
        f.setToDistrictId(DISTRICT);
        f.setRate1To15(new BigDecimal("9.00"));
        f.setRate16To50(new BigDecimal("7.00"));
        f.setRate51To100(new BigDecimal("6.50"));
        f.setRate101To1000(new BigDecimal("6.00"));
        f.setRate1001To1500(new BigDecimal("5.50"));
        f.setRate1501To2000(new BigDecimal("5.50"));
        f.setOdaApplicable(true);
        f.setOdaCharge(new BigDecimal("250.00"));
        f.setStatus(DistrictFreightStatus.ACTIVE);
        return f;
    }

    private DistrictToDistrictFreight d2dStateRow() {
        DistrictToDistrictFreight f = d2dRow();
        f.setToDistrictId(null);
        f.setToStateId(STATE);
        f.setRate16To50(new BigDecimal("4.00"));
        return f;
    }

    private void stubD2dDistrict(DistrictToDistrictFreight f) {
        when(d2dRepository.findByCompanyIdAndFromDistrictIdAndToDistrictId(COMPANY, HOME_DISTRICT, DISTRICT))
                .thenReturn(Optional.of(f));
    }

    private void stubD2dState(DistrictToDistrictFreight f) {
        when(d2dRepository.findByCompanyIdAndFromDistrictIdAndToStateId(COMPANY, HOME_DISTRICT, STATE))
                .thenReturn(Optional.of(f));
    }

    private FreightCalculationResult book20Kg() {
        return service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"));
    }

    private void destination(boolean oda) {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(inState(oda)));
    }

    private static final String NO_RATE_MESSAGE = "No District Level Freight configuration exists for "
            + "ICHALKARANJI -> Pune or its state Maharashtra. "
            + "Set one up under District Level Freight before booking this lane.";

    @Test
    void selfCpIgnoresDistrictRates() {
        bookFrom("CP", BranchRateLevel.SELF, HOME_DISTRICT);
        destination(false);
        stubD2dDistrict(d2dRow());

        assertThatThrownBy(this::book20Kg).isInstanceOf(BusinessRuleException.class).hasMessage(NO_RATE_MESSAGE);
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void districtCpUsesOwnDistrictRateFirst() {
        bookFromDistrictCp();
        destination(false);
        DistrictLevelFreight own = row();
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(own));
        stubD2dDistrict(d2dRow());

        FreightCalculationResult r = book20Kg();

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.STATION_DISTRICT);
        assertThat(r.matchedFreightId()).isEqualTo(own.getId());
        assertThat(r.ratePerKg()).isEqualByComparingTo("8.50");
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void districtCpOwnStateBeatsDistrictStateRate() {
        bookFromDistrictCp();
        destination(false);
        when(repository.findByCompanyIdAndBranchIdAndStateId(COMPANY, BRANCH, STATE))
                .thenReturn(Optional.of(stateRow()));
        stubD2dDistrict(d2dRow());
        stubD2dState(d2dStateRow());

        FreightCalculationResult r = book20Kg();

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.STATION_STATE);
        assertThat(r.ratePerKg()).isEqualByComparingTo("5.00");
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void districtCpFallsBackToDistrictDistrictRate() {
        bookFromDistrictCp();
        destination(true);
        DistrictToDistrictFreight d2d = d2dRow();
        stubD2dDistrict(d2d);
        stubD2dState(d2dStateRow());

        FreightCalculationResult r = book20Kg();

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.DISTRICT_DISTRICT);
        assertThat(r.rateLevel()).isEqualTo(DistrictFreightLevel.DISTRICT);
        assertThat(r.matchedFreightId()).isEqualTo(d2d.getId());
        assertThat(r.weightSlabLabel()).isEqualTo("16-50 KG");
        assertThat(r.ratePerKg()).isEqualByComparingTo("7.00");
        assertThat(r.baseFreight()).isEqualByComparingTo("140.00");
        assertThat(r.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("390.00");
    }

    @Test
    void districtCpFallsBackToDistrictStateRate() {
        bookFromDistrictCp();
        destination(false);
        DistrictToDistrictFreight d2d = d2dStateRow();
        stubD2dState(d2d);

        FreightCalculationResult r = book20Kg();

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.DISTRICT_STATE);
        assertThat(r.rateLevel()).isEqualTo(DistrictFreightLevel.STATE);
        assertThat(r.matchedFreightId()).isEqualTo(d2d.getId());
        assertThat(r.totalFreight()).isEqualByComparingTo("80.00");
    }

    @Test
    void inactiveDistrictRateSkipped() {
        bookFromDistrictCp();
        destination(false);
        DistrictToDistrictFreight inactive = d2dRow();
        inactive.setStatus(DistrictFreightStatus.INACTIVE);
        stubD2dDistrict(inactive);
        stubD2dState(d2dStateRow());

        assertThat(book20Kg().rateSource()).isEqualTo(FreightRateSource.DISTRICT_STATE);

        DistrictToDistrictFreight inactiveState = d2dStateRow();
        inactiveState.setStatus(DistrictFreightStatus.INACTIVE);
        stubD2dState(inactiveState);

        assertThatThrownBy(this::book20Kg).isInstanceOf(BusinessRuleException.class).hasMessage(NO_RATE_MESSAGE);
    }

    @Test
    void districtCpWithoutHomeDistrictPricesAsSelf() {
        bookFrom("CP", BranchRateLevel.DISTRICT, null);
        destination(false);

        assertThatThrownBy(this::book20Kg).isInstanceOf(BusinessRuleException.class).hasMessage(NO_RATE_MESSAGE);
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void nonCpBranchMarkedDistrictPricesAsSelf() {
        bookFrom("BRANCH", BranchRateLevel.DISTRICT, HOME_DISTRICT);
        destination(false);
        stubD2dDistrict(d2dRow());

        assertThatThrownBy(this::book20Kg).isInstanceOf(BusinessRuleException.class).hasMessage(NO_RATE_MESSAGE);
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void customerZoneStillWins() {
        bookFromDistrictCp();
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        stubD2dDistrict(d2dRow());
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        BigDecimal zero = BigDecimal.ZERO;
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                zero, zero, zero, zero, zero, zero, new BigDecimal("120.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CUSTOMER_ZONE);
        assertThat(r.ratePerKg()).isEqualByComparingTo("6.00");
        verifyNoInteractions(d2dRepository);
    }

    @Test
    void manualRateTakesOdaFromDistrictRateWhenNoOwnLane() {
        bookFromDistrictCp();
        destination(true);
        stubD2dDistrict(d2dRow());

        FreightCalculationResult r = service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("20"), new BigDecimal("5"), null);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.MANUAL);
        assertThat(r.matchedFreightId()).isNull();
        assertThat(r.ratePerKg()).isEqualByComparingTo("5.00");
        assertThat(r.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("350.00");
    }

    // ------------------------------------------------------------------ per-box customers

    private static final UUID BOX_ROW = UUID.randomUUID();

    private static final UUID KOLHAPUR = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    private static final String BRANCH_PINCODE = "416115";

    /** Books from a branch whose home district is Kolhapur; the box rate is Kolhapur -> Pune. */
    private void perBoxCustomer(boolean destinationOda, CustomerBoxRateLookupPort.BoxRateRef rate) {
        bookFromBranch(BranchRateLevel.DISTRICT, KOLHAPUR, null);
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, destinationOda,
                        DISTRICT, "PUNE", "Pune", true, "Pune", CITY)));
        when(boxRates.perBoxCustomerName(COMPANY, CUSTOMER)).thenReturn(Optional.of("Jockey"));
        when(boxRates.findActive(COMPANY, CUSTOMER, KOLHAPUR, DISTRICT)).thenReturn(Optional.ofNullable(rate));
        when(districtLookup.findDistrict(KOLHAPUR))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(KOLHAPUR, "KOP", "Kolhapur", true)));
        when(districtLookup.findDistrict(MUMBAI))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(MUMBAI, "MUM", "Mumbai", true)));
        when(coverageLookup.findByPincode(BRANCH_PINCODE)).thenReturn(Optional.of(
                new PincodeCoverageLookupPort.CoverageRef(UUID.randomUUID(), BRANCH_PINCODE, true, false,
                        KOLHAPUR, "KOP", "Kolhapur", true, "Ichalkaranji", null)));
    }

    private void bookFromBranch(BranchRateLevel rateLevel, UUID homeDistrictId, String postalCode) {
        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY))).thenReturn(Optional.of(
                new BranchLookupPort.BranchRef(BRANCH, "ICHALKARANJI", "Ichalkaranji", true,
                        "BRANCH", rateLevel, homeDistrictId, postalCode)));
    }

    private static CustomerBoxRateLookupPort.BoxRateRef boxRate(boolean odaApplicable) {
        return new CustomerBoxRateLookupPort.BoxRateRef(BOX_ROW, new BigDecimal("300.0000"), odaApplicable,
                new BigDecimal("250.0000"));
    }

    @Test
    @DisplayName("a per-box customer pays boxes x rate per box; weight changes nothing")
    void perBoxCustomerPricesBoxesTimesRate() {
        perBoxCustomer(false, boxRate(true));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null, 3);

        assertThat(r.baseFreight()).isEqualByComparingTo("900.00");
        assertThat(r.baseFreight().scale()).isEqualTo(2);
        assertThat(r.totalFreight()).isEqualByComparingTo("900.00");
        assertThat(r.odaApplicable()).isFalse();
        assertThat(r.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CUSTOMER_BOX);
        assertThat(r.boxes()).isEqualTo(3);
        assertThat(r.ratePerBox()).isEqualByComparingTo("300");
        assertThat(r.ratePerKg()).isNull();
        assertThat(r.customerZoneName()).isNull();
        assertThat(r.customerExtraCharges()).isEqualByComparingTo("0");
        assertThat(r.matchedFreightId()).isEqualTo(BOX_ROW);
        assertThat(r.weightSlabLabel()).isEqualTo("3 boxes x ₹300");
        verifyNoInteractions(zoneService, zoneRateService, repository, d2dRepository);

        FreightCalculationResult light = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("1"),
                CUSTOMER, null, 3);
        assertThat(light.totalFreight()).isEqualByComparingTo("900.00");
    }

    @Test
    @DisplayName("one box is labelled in the singular")
    void perBoxSingleBoxLabel() {
        perBoxCustomer(false, boxRate(true));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 1);

        assertThat(r.weightSlabLabel()).isEqualTo("1 box x ₹300");
        assertThat(r.totalFreight()).isEqualByComparingTo("300.00");
    }

    @Test
    @DisplayName("ODA is added when the destination is ODA and the box rate allows it")
    void perBoxAddsOdaWhenPincodeAndRowAllowIt() {
        perBoxCustomer(true, boxRate(true));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null, 3);

        assertThat(r.odaApplicable()).isTrue();
        assertThat(r.odaCharge()).isEqualByComparingTo("250.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("1150.00");
    }

    @Test
    @DisplayName("no ODA when the box rate has ODA turned off, even for an ODA destination")
    void perBoxSkipsOdaWhenRowNotApplicable() {
        perBoxCustomer(true, boxRate(false));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null, 3);

        assertThat(r.odaApplicable()).isFalse();
        assertThat(r.odaCharge()).isEqualByComparingTo("0.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("900.00");
    }

    @Test
    @DisplayName("a per-box customer with no box rate for the district is refused; zones and lanes never consulted")
    void perBoxWithoutDistrictRateRefuses() {
        perBoxCustomer(false, null);

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null, 3))
                .isInstanceOf(com.courier.shared.exception.CustomerRateNotSetException.class)
                .hasMessage("No box rate for Jockey from Kolhapur to Pune. Add it under Customer Box Rates before booking.");
        verifyNoInteractions(zoneService, zoneRateService, repository, d2dRepository);
    }

    @Test
    @DisplayName("Rate Not Setup: an unpriced result keeps the destination but charges nothing")
    void unpricedKeepsDestinationWithZeroCharges() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));

        FreightCalculationResult r = service.unpriced(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), 3);

        assertThat(r.districtName()).isEqualTo("Pune");
        assertThat(r.destinationCityName()).isEqualTo("Pune");
        assertThat(r.chargeableWeight()).isEqualByComparingTo("20");
        assertThat(r.baseFreight()).isEqualByComparingTo("0");
        assertThat(r.odaCharge()).isEqualByComparingTo("0");
        assertThat(r.totalFreight()).isEqualByComparingTo("0");
        assertThat(r.customerExtraCharges()).isEqualByComparingTo("0");
        assertThat(r.customerZoneName()).isNull();
        assertThat(r.rateSource()).isEqualTo(com.courier.modules.districtfreight.domain.FreightRateSource.RATE_NOT_SET);
        verifyNoInteractions(zoneService, zoneRateService, repository, d2dRepository, boxRates);
    }

    @Test
    @DisplayName("Rate Not Setup: calculate lets a CustomerRateNotSetException through without rolling the caller back")
    void calculateDoesNotRollBackOnMissingRate() throws NoSuchMethodException {
        var m = FreightCalculationServiceImpl.class.getMethod("calculate", UUID.class, String.class, UUID.class,
                BigDecimal.class, UUID.class, BigDecimal.class, Integer.class);
        var tx = m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertThat(java.util.Arrays.stream(tx.noRollbackFor())
                .anyMatch(c -> c.isAssignableFrom(com.courier.shared.exception.CustomerRateNotSetException.class)))
                .isTrue();
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL", "0", "-2"}, nullValues = "NULL")
    @DisplayName("a per-box customer needs at least one box")
    void perBoxWithZeroBoxesRefuses(Integer boxes) {
        perBoxCustomer(false, boxRate(true));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null, boxes))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Enter the number of boxes.");
        verifyNoInteractions(zoneService, zoneRateService);
    }

    @Test
    @DisplayName("the 6-argument calculate passes no boxes, so a per-box customer is asked for them")
    void sixArgCalculateHasNoBoxes() {
        perBoxCustomer(false, boxRate(true));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("50"),
                CUSTOMER, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Enter the number of boxes.");
    }

    @Test
    @DisplayName("a per-kg customer is still priced from its zones; the box count is ignored")
    void perKgCustomerStillUsesZones() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(withCity()));
        when(boxRates.perBoxCustomerName(COMPANY, CUSTOMER)).thenReturn(Optional.empty());
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        BigDecimal zero = BigDecimal.ZERO;
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                zero, zero, zero, zero, zero, zero, new BigDecimal("120.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null, 3);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CUSTOMER_ZONE);
        assertThat(r.baseFreight()).isEqualByComparingTo("120.00");
        assertThat(r.boxes()).isNull();
        assertThat(r.ratePerBox()).isNull();
        verify(boxRates, never()).findActive(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a booking with no customer never asks about box rates")
    void walkInSkipsBoxRates() {
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(SERVICEABLE_NON_ODA));
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                null, null, 4);

        assertThat(r.baseFreight()).isEqualByComparingTo("170.00");
        assertThat(r.boxes()).isNull();
        verifyNoInteractions(boxRates);
    }

    // ------------------------------------------------------------------ per-box From district

    @Test
    @DisplayName("the From district of a per-box booking is the booking branch's home district")
    void perBoxUsesBranchHomeDistrictAsFrom() {
        perBoxCustomer(false, boxRate(true));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2);

        assertThat(r.totalFreight()).isEqualByComparingTo("600.00");
        verify(boxRates).findActive(COMPANY, CUSTOMER, KOLHAPUR, DISTRICT);
    }

    @Test
    @DisplayName("a branch with no home district books from the district of its own pincode")
    void perBoxFallsBackToBranchPincodeDistrict() {
        perBoxCustomer(false, boxRate(true));
        bookFromBranch(BranchRateLevel.SELF, null, BRANCH_PINCODE);

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2);

        assertThat(r.totalFreight()).isEqualByComparingTo("600.00");
        verify(boxRates).findActive(COMPANY, CUSTOMER, KOLHAPUR, DISTRICT);
    }

    @Test
    @DisplayName("a branch with a home district and a pincode books from the home district")
    void homeDistrictWinsOverPincode() {
        perBoxCustomer(false, boxRate(true));
        bookFromBranch(BranchRateLevel.DISTRICT, MUMBAI, BRANCH_PINCODE);
        when(boxRates.findActive(COMPANY, CUSTOMER, MUMBAI, DISTRICT)).thenReturn(Optional.of(
                new CustomerBoxRateLookupPort.BoxRateRef(BOX_ROW, new BigDecimal("100.0000"), true,
                        new BigDecimal("250.0000"))));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2);

        assertThat(r.totalFreight()).isEqualByComparingTo("200.00");
        verify(boxRates, never()).findActive(COMPANY, CUSTOMER, KOLHAPUR, DISTRICT);
        verify(coverageLookup, never()).findByPincode(BRANCH_PINCODE);
    }

    @Test
    @DisplayName("a SELF branch with a left-over home district books from the district of its pincode")
    void selfBranchWithStaleHomeDistrictUsesPincode() {
        perBoxCustomer(false, boxRate(true));
        bookFromBranch(BranchRateLevel.SELF, MUMBAI, BRANCH_PINCODE);

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2);

        assertThat(r.totalFreight()).isEqualByComparingTo("600.00");
        verify(boxRates).findActive(COMPANY, CUSTOMER, KOLHAPUR, DISTRICT);
        verify(boxRates, never()).findActive(COMPANY, CUSTOMER, MUMBAI, DISTRICT);
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL", "''", "999999"}, nullValues = "NULL")
    @DisplayName("a branch with no home district and no known pincode cannot book per-box customers")
    void branchWithoutDistrictRefuses(String postalCode) {
        perBoxCustomer(false, boxRate(true));
        bookFromBranch(BranchRateLevel.SELF, null, postalCode);

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Branch ICHALKARANJI has no district. Set its home district or a pincode that is on file "
                        + "before booking per-box customers.");
        verify(boxRates, never()).findActive(any(), any(), any(), any());
    }

    @Test
    @DisplayName("no box rate for the From -> To pair names both districts")
    void noRateForPairRefusesNamingBothDistricts() {
        perBoxCustomer(false, null);
        bookFromBranch(BranchRateLevel.SELF, null, BRANCH_PINCODE);

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No box rate for Jockey from Kolhapur to Pune. Add it under Customer Box Rates before booking.");
        verifyNoInteractions(zoneService, zoneRateService, repository, d2dRepository);
    }

    @Test
    @DisplayName("a rate saved before From districts existed never prices a booking")
    void legacyNullFromRowNeverPrices() {
        perBoxCustomer(false, null);
        when(boxRates.findActive(eq(COMPANY), eq(CUSTOMER), isNull(), eq(DISTRICT)))
                .thenReturn(Optional.of(boxRate(true)));

        assertThatThrownBy(() -> service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("5"),
                CUSTOMER, null, 2))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No box rate for Jockey from Kolhapur to Pune. Add it under Customer Box Rates before booking.");
        verify(boxRates, never()).findActive(eq(COMPANY), eq(CUSTOMER), isNull(), any());
    }

    // ------------------------------------------------------------------ per-box CPs

    private static final UUID CP_BOX_ROW = UUID.randomUUID();
    private static final String NO_CP_RATE =
            "No box rate for CP CP-STR to Nagpur. Add it under CP Box Rates before booking.";

    private void bookFromCp(BranchRateType rateType, boolean destinationOda) {
        when(branchLookup.findBranch(eq(BRANCH), eq(COMPANY))).thenReturn(Optional.of(
                new BranchLookupPort.BranchRef(BRANCH, "CP-STR", "Satara CP", true, "CP", BranchRateLevel.SELF,
                        null, null, rateType)));
        when(coverageLookup.findByPincode(DESTINATION_PINCODE)).thenReturn(Optional.of(
                new PincodeCoverageLookupPort.CoverageRef(PINCODE, DESTINATION_PINCODE, true, destinationOda,
                        DISTRICT, "NAG", "Nagpur", true, "Nagpur", CITY)));
    }

    private void cpRate(String odaCharge) {
        CpBoxRate rate = CpBoxRate.builder().branchId(BRANCH).districtId(DISTRICT)
                .ratePerBox(new BigDecimal("150.0000")).odaApplicable(true)
                .odaCharge(new BigDecimal(odaCharge)).build();
        rate.setId(CP_BOX_ROW);
        when(cpBoxRates.findActive(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.of(rate));
    }

    private FreightCalculationResult bookBoxes(Integer boxes) {
        return service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"), null, null, boxes);
    }

    @Test
    @DisplayName("a per-box CP charges boxes x its rate to the destination district")
    void perBoxCpPricesBoxesTimesRate() {
        bookFromCp(BranchRateType.PER_BOX, false);
        cpRate("250.0000");

        FreightCalculationResult r = bookBoxes(3);

        assertThat(r.baseFreight()).isEqualByComparingTo("450.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("450.00");
        assertThat(r.odaApplicable()).isFalse();
        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CP_BOX);
        assertThat(r.boxes()).isEqualTo(3);
        assertThat(r.ratePerBox()).isEqualByComparingTo("150");
        assertThat(r.ratePerKg()).isNull();
        assertThat(r.matchedFreightId()).isEqualTo(CP_BOX_ROW);
        assertThat(r.weightSlabLabel()).isEqualTo("3 boxes x ₹150");
        verifyNoInteractions(zoneService, zoneRateService, repository, d2dRepository, boxRates);
    }

    @Test
    @DisplayName("ODA is added when both the CP rate and the destination are ODA")
    void perBoxCpAddsOdaWhenBothOda() {
        bookFromCp(BranchRateType.PER_BOX, true);
        cpRate("350.0000");

        FreightCalculationResult r = bookBoxes(3);

        assertThat(r.odaApplicable()).isTrue();
        assertThat(r.odaCharge()).isEqualByComparingTo("350.00");
        assertThat(r.totalFreight()).isEqualByComparingTo("800.00");
    }

    @Test
    @DisplayName("a per-box CP with no rate is refused; District Level Freight is never a fallback")
    void perBoxCpWithoutRateIsRefused() {
        bookFromCp(BranchRateType.PER_BOX, false);

        assertThatThrownBy(() -> bookBoxes(3)).isInstanceOf(BusinessRuleException.class).hasMessage(NO_CP_RATE);
        verifyNoInteractions(repository, d2dRepository);
    }

    @Test
    @DisplayName("an inactive CP rate does not price")
    void perBoxCpInactiveRateIsRefused() {
        bookFromCp(BranchRateType.PER_BOX, false);
        // findActive filters on status, so an inactive row comes back empty.
        when(cpBoxRates.findActive(COMPANY, BRANCH, DISTRICT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookBoxes(3)).isInstanceOf(BusinessRuleException.class).hasMessage(NO_CP_RATE);
        verifyNoInteractions(repository, d2dRepository);
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL", "0"}, nullValues = "NULL")
    @DisplayName("a per-box CP needs at least one box")
    void perBoxCpWithoutBoxesIsRefused(Integer boxes) {
        bookFromCp(BranchRateType.PER_BOX, false);
        cpRate("250.0000");

        assertThatThrownBy(() -> bookBoxes(boxes)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Enter the number of boxes.");
    }

    @Test
    @DisplayName("a business customer at a per-box CP is priced by the customer's own rules")
    void customerPickedAtPerBoxCpUsesCustomerRules() {
        bookFromCp(BranchRateType.PER_BOX, false);
        when(boxRates.perBoxCustomerName(COMPANY, CUSTOMER)).thenReturn(Optional.empty());
        when(zoneService.resolve(CUSTOMER, DISTRICT, CITY)).thenReturn(Optional.of(
                new PricingZoneView(null, "Acme", java.util.List.of(), true)));
        BigDecimal zero = BigDecimal.ZERO;
        when(zoneRateService.calculate(any())).thenReturn(new ZoneRateService.Quote(UUID.randomUUID(), "Zone A",
                new BigDecimal("20"), new BigDecimal("20"), new BigDecimal("6.00"), new BigDecimal("120.00"),
                zero, zero, zero, zero, zero, zero, new BigDecimal("120.00")));

        FreightCalculationResult r = service.calculate(BRANCH, DESTINATION_PINCODE, null, new BigDecimal("20"),
                CUSTOMER, null, 3);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CUSTOMER_ZONE);
        assertThat(r.baseFreight()).isEqualByComparingTo("120.00");
        verifyNoInteractions(cpBoxRates);
    }

    @Test
    @DisplayName("a per-kg CP is priced from District Level Freight as before")
    void perKgCpUnchanged() {
        bookFromCp(BranchRateType.PER_KG, false);
        when(repository.findByCompanyIdAndBranchIdAndDistrictId(COMPANY, BRANCH, DISTRICT))
                .thenReturn(Optional.of(row()));

        FreightCalculationResult r = bookBoxes(3);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.STATION_DISTRICT);
        assertThat(r.baseFreight()).isEqualByComparingTo("170.00");
        verifyNoInteractions(cpBoxRates);
    }

    @Test
    @DisplayName("a typed Rate/KG (Consignment Booking) never turns a per-box CP booking into per kg")
    void typedRateAtPerBoxCpStillPricesPerBox() {
        bookFromCp(BranchRateType.PER_BOX, false);
        cpRate("250.0000");

        FreightCalculationResult r = service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("20"), new BigDecimal("5"), 3);

        assertThat(r.rateSource()).isEqualTo(FreightRateSource.CP_BOX);
        assertThat(r.totalFreight()).isEqualByComparingTo("450.00");
    }

    @Test
    @DisplayName("a typed Rate/KG does not price a per-box CP lane that has no box rate")
    void typedRateAtPerBoxCpWithoutRateIsRefused() {
        bookFromCp(BranchRateType.PER_BOX, false);

        assertThatThrownBy(() -> service.calculateManual(BRANCH, DESTINATION_PINCODE, null,
                new BigDecimal("20"), new BigDecimal("5"), 3))
                .isInstanceOf(BusinessRuleException.class).hasMessage(NO_CP_RATE);
        verifyNoInteractions(repository, d2dRepository);
    }
}
