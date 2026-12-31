package com.courier.modules.districtfreight.api;

import com.courier.modules.districtfreight.api.dto.FreightCalculationRequest;
import com.courier.modules.districtfreight.api.dto.FreightCalculationResponse;
import com.courier.modules.districtfreight.application.DistrictLevelFreightExcelImportService;
import com.courier.modules.districtfreight.application.DistrictLevelFreightService;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DistrictFreightTbbMaskingTest {

    private final DistrictLevelFreightMapper mapper = mock(DistrictLevelFreightMapper.class);
    private final DistrictLevelFreightController controller = new DistrictLevelFreightController(
            mock(DistrictLevelFreightService.class), mapper, mock(DistrictLevelFreightExcelImportService.class),
            mock(FreightCalculationService.class), new TbbChargeVisibility(mock(PaymentModeRepository.class)));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private FreightCalculationResponse calculate(String role, UUID businessCustomerId) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@acme.test",
                Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        FreightCalculationRequest request = mock(FreightCalculationRequest.class);
        when(request.businessCustomerId()).thenReturn(businessCustomerId);
        when(mapper.toResponse((com.courier.modules.districtfreight.application.FreightCalculationResult) any()))
                .thenReturn(new FreightCalculationResponse(UUID.randomUUID(), null, null, null, null, null, "Pune",
                        "411001", "Pune", BigDecimal.TEN, "Zone A", new BigDecimal("50"), new BigDecimal("500"),
                        true, new BigDecimal("100"), new BigDecimal("600"), "Zone A", new BigDecimal("40"), null,
                        "Maharashtra", null, null, null, null, null, false, false));
        return controller.calculate(request).data();
    }

    @Test
    @DisplayName("a non-admin pricing a TBB customer's booking gets no rate or freight")
    void tbbCustomerHiddenFromNonAdmin() {
        FreightCalculationResponse r = calculate(Roles.OPERATOR, UUID.randomUUID());

        assertThat(r.chargesHidden()).isTrue();
        assertThat(r.ratePerKg()).isNull();
        assertThat(r.baseFreight()).isNull();
        assertThat(r.totalFreight()).isNull();
        assertThat(r.odaCharge()).isNull();
        assertThat(r.customerExtraCharges()).isNull();
        assertThat(r.odaApplicable()).isTrue();
        assertThat(r.destinationCityName()).isEqualTo("Pune");
    }

    @Test
    @DisplayName("a walk-in booking, and an admin's TBB booking, show the freight")
    void shownOtherwise() {
        assertThat(calculate(Roles.OPERATOR, null).totalFreight()).isEqualByComparingTo("600");
        assertThat(calculate(Roles.COMPANY_ADMIN, UUID.randomUUID()).totalFreight()).isEqualByComparingTo("600");
    }
}
