package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.customerpricing.domain.PricingZoneRepository;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneRateRepository;
import com.courier.modules.customerpricing.domain.ZoneRateSlab;
import com.courier.modules.customerpricing.domain.ZoneRateSlabRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Listing every rate card reads rates, slabs and customer names in bulk, not once per zone
 *  (1463 zones on prod took 8 s as one-query-per-zone). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ZoneRateServiceSearchTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUST_A = UUID.randomUUID();
    private static final UUID CUST_B = UUID.randomUUID();

    @Mock private ZoneRateRepository rates;
    @Mock private ZoneRateSlabRepository slabs;
    @Mock private PricingZoneRepository zones;
    @Mock private PricingZoneService zoneService;
    @Mock private CustomerService customerService;
    @Mock private AuditService auditService;

    private ZoneRateServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ZoneRateServiceImpl(rates, slabs, zones, zoneService, customerService, auditService);
        CompanyContext.setCompanyId(COMPANY);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private static PricingZone zone(String name, UUID customer) {
        PricingZone z = PricingZone.builder().zoneName(name).customerId(customer).build();
        z.setId(UUID.randomUUID());
        return z;
    }

    private static ZoneRate rate(PricingZone z) {
        ZoneRate r = new ZoneRate();
        r.setId(UUID.randomUUID());
        r.setZoneId(z.getId());
        return r;
    }

    private static ZoneRateSlab slab(ZoneRate r, String min) {
        ZoneRateSlab s = new ZoneRateSlab();
        s.setRateId(r.getId());
        s.setMinWeight(new BigDecimal(min));
        s.setRatePerKg(BigDecimal.TEN);
        return s;
    }

    private static Customer customer(String name) {
        Customer c = mock(Customer.class);
        when(c.displayName()).thenReturn(name);
        return c;
    }

    @Test
    @DisplayName("search: one bulk read each for rates and slabs, one name lookup per customer, zones without a rate left out")
    void bulkReads() {
        PricingZone a1 = zone("A1", CUST_A), a2 = zone("A2", CUST_A), b1 = zone("B1", CUST_B);
        ZoneRate r1 = rate(a1), r3 = rate(b1);
        when(zones.search(COMPANY, null, null, null)).thenReturn(List.of(a1, a2, b1));
        when(rates.findByZones(eq(COMPANY), anyCollection())).thenReturn(List.of(r3, r1));
        when(slabs.findByRates(eq(COMPANY), anyCollection()))
                .thenReturn(List.of(slab(r1, "0"), slab(r3, "0"), slab(r1, "10")));
        Customer ca = customer("Alpha"), cb = customer("Beta");
        when(customerService.getById(CUST_A)).thenReturn(ca);
        when(customerService.getById(CUST_B)).thenReturn(cb);

        List<ZoneRateView> out = service.search(null);

        assertThat(out).extracting(v -> v.zone().getZoneName()).containsExactly("A1", "B1");
        assertThat(out.get(0).customerName()).isEqualTo("Alpha");
        assertThat(out.get(0).slabs()).hasSize(2);
        assertThat(out.get(1).customerName()).isEqualTo("Beta");
        assertThat(out.get(1).slabs()).hasSize(1);
        verify(rates, never()).findByZone(any(), any());
        verify(slabs, never()).findByRate(any(), any());
        verify(customerService, times(1)).getById(CUST_A);
        verify(customerService, times(1)).getById(CUST_B);
    }
}
