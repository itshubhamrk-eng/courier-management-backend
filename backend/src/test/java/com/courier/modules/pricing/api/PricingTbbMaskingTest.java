package com.courier.modules.pricing.api;

import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.pricing.api.dto.ChargeBreakup;
import com.courier.modules.pricing.api.dto.PricingRequest;
import com.courier.modules.pricing.api.dto.PricingResponse;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PricingTbbMaskingTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();

    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final PricingMapper mapper = mock(PricingMapper.class);
    private final PricingController controller = new PricingController(mock(PricingEngine.class), mapper,
            new TbbChargeVisibility(modes), mock(com.courier.modules.customer.application.CustomerService.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private PricingResponse calculate(String role, UUID paymentModeId) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@acme.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        when(modes.findTbbModeIds(COMPANY)).thenReturn(List.of(TBB));
        PricingRequest request = mock(PricingRequest.class);
        when(request.paymentModeId()).thenReturn(paymentModeId);
        when(mapper.toResponse(any(), any())).thenReturn(new PricingResponse(null, null, null, "R1", UUID.randomUUID(),
                "RATE1", "Rate one", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, "KG", null,
                new ChargeBreakup(new BigDecimal("500"), null, null, null, null, null, List.of(), new BigDecimal("90"),
                        null, null, new BigDecimal("590")), false));
        return controller.calculate(request).data();
    }

    @Test
    @DisplayName("a non-admin pricing a TBB shipment gets weights but no money")
    void tbbHiddenFromNonAdmin() {
        PricingResponse r = calculate(Roles.OPERATOR, TBB);

        assertThat(r.chargesHidden()).isTrue();
        assertThat(r.chargeBreakup()).isNull();
        assertThat(r.matchedRateId()).isNull();
        assertThat(r.chargeableWeight()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("a non-admin pricing a PAID shipment and an admin pricing TBB both get the money")
    void shownOtherwise() {
        assertThat(calculate(Roles.OPERATOR, PAID).chargeBreakup().netAmount()).isEqualByComparingTo("590");
        assertThat(calculate(Roles.COMPANY_ADMIN, TBB).chargeBreakup().netAmount()).isEqualByComparingTo("590");
    }
}
