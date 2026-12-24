package com.courier.modules.districtfreight.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DistrictToDistrictFreightTest {

    private DistrictToDistrictFreight row() {
        DistrictToDistrictFreight f = new DistrictToDistrictFreight();
        f.setFromDistrictId(UUID.randomUUID());
        f.setToDistrictId(UUID.randomUUID());
        f.setRate1To15(new BigDecimal("10.00"));
        f.setRate16To50(new BigDecimal("8.50"));
        f.setRate51To100(new BigDecimal("8.00"));
        f.setRate101To1000(new BigDecimal("7.50"));
        f.setRate1001To1500(new BigDecimal("6.00"));
        f.setRate1501To2000(new BigDecimal("5.50"));
        return f;
    }

    @Test
    @DisplayName("matches the same slab and label as District Level Freight")
    void matchesSameSlabAsDistrictLevelFreight() {
        DistrictLevelFreight station = new DistrictLevelFreight();
        station.setRate16To50(new BigDecimal("8.50"));

        DistrictLevelFreight.SlabMatch match = row().matchWeightSlab(new BigDecimal("20")).orElseThrow();

        assertThat(match.ratePerKg()).isEqualByComparingTo("8.50");
        assertThat(match.label()).isEqualTo(station.matchWeightSlab(new BigDecimal("20")).orElseThrow().label());
    }

    @Test
    @DisplayName("a row keyed by state reports STATE level, one keyed by district DISTRICT")
    void stateRowReportsStateLevel() {
        DistrictToDistrictFreight f = row();
        assertThat(f.level()).isEqualTo(DistrictFreightLevel.DISTRICT);

        f.setToDistrictId(null);
        f.setToStateId(UUID.randomUUID());

        assertThat(f.isStateLevel()).isTrue();
        assertThat(f.level()).isEqualTo(DistrictFreightLevel.STATE);
    }

    @Test
    @DisplayName("defaults match District Level Freight: ODA applicable at 250, ACTIVE")
    void defaults() {
        DistrictToDistrictFreight f = new DistrictToDistrictFreight();

        assertThat(f.isOdaApplicable()).isTrue();
        assertThat(f.getOdaCharge()).isEqualByComparingTo("250");
        assertThat(f.getStatus()).isEqualTo(DistrictFreightStatus.ACTIVE);
    }
}
