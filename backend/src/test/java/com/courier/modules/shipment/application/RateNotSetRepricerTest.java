package com.courier.modules.shipment.application;

import com.courier.modules.customerpricing.application.CustomerRatesChanged;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The automatic re-rate of "Rate Not Setup" shipments: per company, as the system, one shipment at a time. */
class RateNotSetRepricerTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentService shipmentService = mock(ShipmentService.class);
    private final RateNotSetRepricer repricer = new RateNotSetRepricer(shipments, shipmentService);

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("each pending shipment is tried as the company's system admin; one failure does not stop the rest")
    void repricesEveryPendingShipment() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        when(shipments.findRateNotSetIds(COMPANY)).thenReturn(List.of(a, b, c));
        List<UUID> companies = new ArrayList<>();
        List<Boolean> admins = new ArrayList<>();
        when(shipmentService.applyPendingRate(any())).thenAnswer(i -> {
            companies.add(CompanyContext.getCompanyId().orElse(null));
            admins.add(SecurityUtils.getCurrentUser().map(u -> u.hasRole(Roles.COMPANY_ADMIN)
                    && COMPANY.equals(u.companyId())).orElse(false));
            if (b.equals(i.getArgument(0))) {
                throw new IllegalStateException("boom");
            }
            return a.equals(i.getArgument(0)) ? ShipmentService.PendingRateOutcome.APPLIED
                    : ShipmentService.PendingRateOutcome.STILL_NO_RATE;
        });

        int applied = repricer.repriceCompany(COMPANY);

        assertThat(applied).isEqualTo(1);
        assertThat(companies).containsOnly(COMPANY).hasSize(3);
        assertThat(admins).containsOnly(true);
        // Nothing leaks onto the calling thread.
        assertThat(CompanyContext.getCompanyId()).isEmpty();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("a rate change after commit re-rates that company; the sweep covers every company with pending shipments")
    void eventAndSweep() {
        UUID other = UUID.randomUUID();
        when(shipments.findRateNotSetIds(any())).thenReturn(List.of());
        when(shipments.findCompaniesWithRateNotSet()).thenReturn(List.of(COMPANY, other));

        repricer.onRatesChanged(new CustomerRatesChanged(COMPANY));
        verify(shipments).findRateNotSetIds(COMPANY);
        verify(shipments, never()).findRateNotSetIds(other);

        repricer.sweep();
        verify(shipments).findRateNotSetIds(other);
    }
}
