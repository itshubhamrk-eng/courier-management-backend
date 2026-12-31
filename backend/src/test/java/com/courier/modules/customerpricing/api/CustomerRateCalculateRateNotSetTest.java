package com.courier.modules.customerpricing.api;

import com.courier.modules.customerpricing.application.ZoneRateService;
import com.courier.shared.exception.CustomerRateNotSetException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CustomerRateCalculateRateNotSetTest {

    @Test
    @DisplayName("a customer with no rate for the destination: zero money and rateNotSet, not an error")
    void noRateIsZeroWithFlag() {
        ZoneRateService service = mock(ZoneRateService.class);
        when(service.calculate(any())).thenThrow(new CustomerRateNotSetException("No active pricing zone"));
        CustomerRateController controller = new CustomerRateController(service);

        CustomerRateDtos.CalculateResponse r = controller.calculate(new CustomerRateDtos.CalculateRequest(
                UUID.randomUUID(), UUID.randomUUID(), null, new BigDecimal("12"), null, false, null)).data();

        assertThat(r.rateNotSet()).isTrue();
        assertThat(r.total()).isEqualByComparingTo("0");
        assertThat(r.freight()).isEqualByComparingTo("0");
        assertThat(r.chargeableWeight()).isEqualByComparingTo("12");
    }
}
