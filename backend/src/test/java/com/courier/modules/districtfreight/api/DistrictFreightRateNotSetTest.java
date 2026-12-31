package com.courier.modules.districtfreight.api;

import com.courier.modules.districtfreight.api.dto.FreightCalculationRequest;
import com.courier.modules.districtfreight.api.dto.FreightCalculationResponse;
import com.courier.modules.districtfreight.application.DistrictLevelFreightExcelImportService;
import com.courier.modules.districtfreight.application.DistrictLevelFreightService;
import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.districtfreight.application.FreightCalculationService;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.DistrictFreightLevel;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.FreightRateSource;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.shared.exception.CustomerRateNotSetException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The booking screen's live freight preview: a TBB customer with no rate is 200 with zero money and rateNotSet. */
class DistrictFreightRateNotSetTest {

    private final FreightCalculationService freight = mock(FreightCalculationService.class);
    private final DistrictLevelFreightController controller = new DistrictLevelFreightController(
            mock(DistrictLevelFreightService.class),
            new DistrictLevelFreightMapper(mock(BranchLookupPort.class), mock(DistrictLookupPort.class)),
            mock(DistrictLevelFreightExcelImportService.class), freight,
            new TbbChargeVisibility(mock(PaymentModeRepository.class)));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private FreightCalculationResponse calculate(String role, UUID customer) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@acme.test",
                Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        FreightCalculationRequest request = mock(FreightCalculationRequest.class);
        when(request.businessCustomerId()).thenReturn(customer);
        when(request.chargeableWeight()).thenReturn(BigDecimal.TEN);
        when(request.destinationPincode()).thenReturn("411001");
        return controller.calculate(request).data();
    }

    private void noRate() {
        when(freight.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new CustomerRateNotSetException("Customer rate not set up for Pune."));
        when(freight.unpriced(any(), any(), any(), any(), any())).thenReturn(new FreightCalculationResult(null,
                UUID.randomUUID(), "PUNE", "Pune", UUID.randomUUID(), "PUN", "Pune", UUID.randomUUID(), "411001",
                "Pune", BigDecimal.TEN, "Rate not set up", null, BigDecimal.ZERO, false, BigDecimal.ZERO,
                BigDecimal.ZERO, null, BigDecimal.ZERO, DistrictFreightLevel.DISTRICT, null, null,
                FreightRateSource.RATE_NOT_SET, null, null));
    }

    @Test
    @DisplayName("Company Admin: zero freight and rateNotSet, not an error")
    void adminGetsZeroAndFlag() {
        noRate();
        FreightCalculationResponse r = calculate(Roles.COMPANY_ADMIN, UUID.randomUUID());

        assertThat(r.rateNotSet()).isTrue();
        assertThat(r.totalFreight()).isEqualByComparingTo("0");
        assertThat(r.destinationCityName()).isEqualTo("Pune");
    }

    @Test
    @DisplayName("a non-admin still learns rateNotSet, with the money hidden")
    void nonAdminGetsFlagHidden() {
        noRate();
        FreightCalculationResponse r = calculate(Roles.OPERATOR, UUID.randomUUID());

        assertThat(r.rateNotSet()).isTrue();
        assertThat(r.chargesHidden()).isTrue();
    }

    @Test
    @DisplayName("a walk-in booking with no rate is still an error")
    void walkInStillRefused() {
        when(freight.calculate(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new CustomerRateNotSetException("x"));
        assertThatThrownBy(() -> calculate(Roles.COMPANY_ADMIN, null)).isInstanceOf(CustomerRateNotSetException.class);
    }
}
