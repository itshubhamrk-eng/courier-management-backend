package com.courier.modules.districtfreight.api;

import com.courier.modules.company.domain.BranchRateLevel;
import com.courier.modules.districtfreight.api.dto.FreightCalculationResponse;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.DistrictFreightLevel;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.FreightRateSource;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DistrictLevelFreightMapperTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID HOME_DISTRICT = UUID.randomUUID();

    @Mock private BranchLookupPort branchLookup;
    @Mock private DistrictLookupPort districtLookup;
    @InjectMocks private DistrictLevelFreightMapper mapper;

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static FreightCalculationResult pricedFrom(FreightRateSource source) {
        BigDecimal one = BigDecimal.ONE;
        return new FreightCalculationResult(null, BRANCH, "BR", "Branch", null, "D", "District", null, "411001",
                "Pune", one, "1-15 KG", one, one, false, one, one, null, one, DistrictFreightLevel.DISTRICT,
                null, null, source);
    }

    @ParameterizedTest
    @EnumSource(value = FreightRateSource.class, names = {"DISTRICT_DISTRICT", "DISTRICT_STATE"})
    void districtPricedResponseNamesTheHomeDistrict(FreightRateSource source) {
        when(branchLookup.findBranch(BRANCH, COMPANY)).thenReturn(Optional.of(new BranchLookupPort.BranchRef(
                BRANCH, "BR", "Branch", true, "CP", BranchRateLevel.DISTRICT, HOME_DISTRICT)));
        when(districtLookup.findDistrict(HOME_DISTRICT)).thenReturn(Optional.of(
                new DistrictLookupPort.DistrictRef(HOME_DISTRICT, "KOP", "Kolhapur", true)));

        FreightCalculationResponse response = mapper.toResponse(pricedFrom(source));

        assertThat(response.rateSource()).isEqualTo(source);
        assertThat(response.fromDistrictName()).isEqualTo("Kolhapur");
    }

    @ParameterizedTest
    @EnumSource(value = FreightRateSource.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"DISTRICT_DISTRICT", "DISTRICT_STATE"})
    void otherSourcesCarryNoFromDistrict(FreightRateSource source) {
        FreightCalculationResponse response = mapper.toResponse(pricedFrom(source));

        assertThat(response.rateSource()).isEqualTo(source);
        assertThat(response.fromDistrictName()).isNull();
        verifyNoInteractions(branchLookup, districtLookup);
    }
}
