package com.courier.modules.pricing.api;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.pricing.api.dto.PricingRequest;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.modules.pricing.application.command.PricingCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The pricing preview (Instant Booking's rate cards) takes the business customer's own
 *  minimum chargeable weight, so it matches the booking the server saves. */
class PricingCustomerMinimumTest {

    private static final UUID CUSTOMER = UUID.randomUUID();

    private final PricingEngine engine = mock(PricingEngine.class);
    private final CustomerService customers = mock(CustomerService.class);
    private final PricingController controller = new PricingController(engine, new PricingMapper(),
            new TbbChargeVisibility(mock(PaymentModeRepository.class)), customers);

    private static PricingRequest request(UUID businessCustomerId) {
        return new PricingRequest(UUID.randomUUID(), null, "411001", "400001", UUID.randomUUID(), null,
                UUID.randomUUID(), new BigDecimal("8.000"), null, 1, null, null, null, null,
                LocalDate.of(2027, 1, 1), null, null, null, businessCustomerId);
    }

    private PricingCommand priced(PricingRequest request) {
        try {
            controller.calculate(request);
        } catch (RuntimeException ignored) {
            // the mocked engine returns no result; only the command it was given matters here
        }
        ArgumentCaptor<PricingCommand> c = ArgumentCaptor.forClass(PricingCommand.class);
        verify(engine).calculate(c.capture());
        return c.getValue();
    }

    @Test
    @DisplayName("a business customer's minimum chargeable weight reaches the Pricing Engine")
    void customerMinimumPassedOn() {
        when(customers.getById(CUSTOMER)).thenReturn(
                Customer.builder().minChargeableWeightKg(new BigDecimal("5.000")).build());

        assertThat(priced(request(CUSTOMER)).minimumChargeableWeight()).isEqualByComparingTo("5.000");
    }

    @Test
    @DisplayName("no business customer, or one without a minimum: the company default applies")
    void noCustomerMinimum() {
        assertThat(priced(request(null)).minimumChargeableWeight()).isNull();
        verify(customers, never()).getById(any());
    }
}
