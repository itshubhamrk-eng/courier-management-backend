package com.courier.modules.districtfreight.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FreightRateSourceTest {

    @Test
    void isPerBoxOnlyForBoxSources() {
        for (FreightRateSource source : FreightRateSource.values()) {
            assertThat(source.isPerBox()).as(source.name())
                    .isEqualTo(source == FreightRateSource.CUSTOMER_BOX || source == FreightRateSource.CP_BOX);
        }
    }
}
