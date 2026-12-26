package com.courier.modules.customerpricing.infrastructure;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The adapter's mapping only; the query itself is checked against MySQL in
 *  {@code CustomerBoxRateRepositoryTest}. */
@ExtendWith(MockitoExtension.class)
class CustomerBoxRateDirectoryTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID FROM = UUID.randomUUID();
    private static final UUID DISTRICT = UUID.randomUUID();

    @Mock private CustomerRepository customerRepository;
    @Mock private CustomerBoxRateRepository boxRateRepository;
    @InjectMocks private CustomerBoxRateDirectory directory;

    private static Customer customer(CustomerRateType rateType) {
        Customer c = new Customer();
        c.setCustomerType(CustomerType.BUSINESS);
        c.setCompanyName(" Jockey ");
        c.setFirstName("Page");
        c.setRateType(rateType);
        return c;
    }

    @Test
    void perBoxCustomerIsNamed() {
        when(customerRepository.findByIdWithinCompany(CUSTOMER, COMPANY))
                .thenReturn(Optional.of(customer(CustomerRateType.PER_BOX)));

        assertThat(directory.perBoxCustomerName(COMPANY, CUSTOMER)).contains("Jockey");
    }

    @Test
    void perKgCustomerIsNotPerBox() {
        when(customerRepository.findByIdWithinCompany(CUSTOMER, COMPANY))
                .thenReturn(Optional.of(customer(CustomerRateType.PER_KG)));

        assertThat(directory.perBoxCustomerName(COMPANY, CUSTOMER)).isEmpty();
    }

    @Test
    void unknownCustomerIsNotPerBox() {
        when(customerRepository.findByIdWithinCompany(CUSTOMER, COMPANY)).thenReturn(Optional.empty());

        assertThat(directory.perBoxCustomerName(COMPANY, CUSTOMER)).isEmpty();
    }

    @Test
    void activeRowIsMapped() {
        CustomerBoxRate row = CustomerBoxRate.builder().customerId(CUSTOMER).fromDistrictId(FROM).districtId(DISTRICT)
                .ratePerBox(new BigDecimal("350.0000")).odaApplicable(false)
                .odaCharge(new BigDecimal("100.0000")).build();
        row.setId(UUID.randomUUID());
        when(boxRateRepository.findActive(COMPANY, CUSTOMER, FROM, DISTRICT)).thenReturn(Optional.of(row));

        assertThat(directory.findActive(COMPANY, CUSTOMER, FROM, DISTRICT)).contains(
                new CustomerBoxRateLookupPort.BoxRateRef(row.getId(), new BigDecimal("350.0000"), false,
                        new BigDecimal("100.0000")));
    }

    @Test
    void noRowIsEmpty() {
        when(boxRateRepository.findActive(COMPANY, CUSTOMER, FROM, DISTRICT)).thenReturn(Optional.empty());

        assertThat(directory.findActive(COMPANY, CUSTOMER, FROM, DISTRICT)).isEmpty();
    }

    @Test
    void noFromDistrictNeverMatchesALegacyRow() {
        assertThat(directory.findActive(COMPANY, CUSTOMER, null, DISTRICT)).isEmpty();
        verify(boxRateRepository, never()).findActive(any(), any(), any(), any());
    }
}
