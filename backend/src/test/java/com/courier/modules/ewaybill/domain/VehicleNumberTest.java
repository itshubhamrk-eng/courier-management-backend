package com.courier.modules.ewaybill.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class VehicleNumberTest {

    @Test
    void normalizesSpacesDashesAndCase() {
        assertThat(VehicleNumber.normalize("mh 12-ab 1234")).isEqualTo("MH12AB1234");
        assertThat(VehicleNumber.normalize("  ")).isNull();
        assertThat(VehicleNumber.normalize(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MH12AB1234", "MH121234", "MH12A1234", "MH12ABC1234", "ABC1234", "TM123456"})
    void acceptsTheGovernmentsFormats(String number) {
        assertThat(VehicleNumber.isValid(number)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"MH12", "12AB1234", ""})
    void refusesOthers(String number) {
        assertThat(VehicleNumber.isValid(number)).isFalse();
    }
}
