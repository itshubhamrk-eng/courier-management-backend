package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customerpricing.domain.PricingZone;
import com.courier.modules.customerpricing.domain.PricingZoneRepository;
import com.courier.modules.customerpricing.domain.ZoneRate;
import com.courier.modules.customerpricing.domain.ZoneRateRepository;
import com.courier.modules.customerpricing.domain.ZoneRateSlabRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.CustomerRateNotSetException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** "No rate" from a TBB customer's zone rate card is its own exception, and never rolls back the
 *  booking transaction that asked (Rate Not Setup books the shipment anyway). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ZoneRateServiceRateNotSetTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID DISTRICT = UUID.randomUUID();

    @Mock private ZoneRateRepository rates;
    @Mock private ZoneRateSlabRepository slabs;
    @Mock private PricingZoneRepository zones;
    @Mock private PricingZoneService zoneService;
    @Mock private CustomerService customerService;
    @Mock private AuditService auditService;

    private ZoneRateServiceImpl service;
    private final PricingZone zone = PricingZone.builder().zoneName("Zone A").customerId(CUSTOMER).build();

    @BeforeEach
    void setUp() {
        service = new ZoneRateServiceImpl(rates, slabs, zones, zoneService, customerService, auditService);
        CompanyContext.setCompanyId(COMPANY);
        zone.setId(UUID.randomUUID());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private ZoneRateService.QuoteCommand quote() {
        return new ZoneRateService.QuoteCommand(CUSTOMER, DISTRICT, null, new BigDecimal("20"), null, false, null);
    }

    @Test
    @DisplayName("no zone of the customer covers the destination: CustomerRateNotSetException")
    void noZone() {
        when(zoneService.resolve(CUSTOMER, DISTRICT, null)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(quote())).isInstanceOf(CustomerRateNotSetException.class);
    }

    @Test
    @DisplayName("the zone has no active rate: CustomerRateNotSetException")
    void noActiveRate() {
        when(zoneService.resolve(CUSTOMER, DISTRICT, null))
                .thenReturn(Optional.of(new PricingZoneView(zone, "Acme", List.of(), false)));
        when(rates.findByZone(COMPANY, zone.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.calculate(quote())).isInstanceOf(CustomerRateNotSetException.class)
                .hasMessageContaining("Zone A");
    }

    @Test
    @DisplayName("no weight slab covers the weight: CustomerRateNotSetException")
    void noSlab() {
        ZoneRate rate = ZoneRate.builder().zoneId(zone.getId()).customerId(CUSTOMER).build();
        rate.setId(UUID.randomUUID());
        when(zoneService.resolve(CUSTOMER, DISTRICT, null))
                .thenReturn(Optional.of(new PricingZoneView(zone, "Acme", List.of(), true)));
        when(rates.findByZone(COMPANY, zone.getId())).thenReturn(Optional.of(rate));
        when(slabs.findByRate(any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.calculate(quote())).isInstanceOf(CustomerRateNotSetException.class)
                .hasMessageContaining("No weight slab");
    }

    @Test
    @DisplayName("calculate does not mark the caller's transaction rollback-only on a missing rate")
    void noRollbackOnMissingRate() throws NoSuchMethodException {
        Transactional tx = ZoneRateServiceImpl.class.getMethod("calculate", ZoneRateService.QuoteCommand.class)
                .getAnnotation(Transactional.class);
        assertThat(Arrays.stream(tx.noRollbackFor())
                .anyMatch(c -> c.isAssignableFrom(CustomerRateNotSetException.class))).isTrue();
    }
}
