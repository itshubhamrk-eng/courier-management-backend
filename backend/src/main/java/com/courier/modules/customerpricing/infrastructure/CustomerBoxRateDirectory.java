package com.courier.modules.customerpricing.infrastructure;

import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.domain.CustomerBoxRateLookupPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Answers freight calculation's per-box questions from the customer master and the customer
 * box rate list. Both reads are scoped to the given company. The customer is read through
 * its repository rather than {@code CustomerService.getById} so an unknown customer id
 * answers "not per box" (and the booking goes on to the per-kg rules exactly as before)
 * instead of failing here.
 */
@Component
@RequiredArgsConstructor
public class CustomerBoxRateDirectory implements CustomerBoxRateLookupPort {

    private final CustomerRepository customerRepository;
    private final CustomerBoxRateRepository boxRateRepository;

    @Override
    @Transactional(readOnly = true)
    public Optional<String> perBoxCustomerName(UUID companyId, UUID customerId) {
        if (companyId == null || customerId == null) {
            return Optional.empty();
        }
        return customerRepository.findByIdWithinCompany(customerId, companyId)
                .filter(c -> c.getRateType() == CustomerRateType.PER_BOX)
                .map(Customer::displayName);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BoxRateRef> findActive(UUID companyId, UUID customerId, UUID fromDistrictId,
                                           UUID toDistrictId) {
        // A null From would only ever find rows saved before From districts existed, which never price.
        if (companyId == null || customerId == null || fromDistrictId == null || toDistrictId == null) {
            return Optional.empty();
        }
        return boxRateRepository.findActive(companyId, customerId, fromDistrictId, toDistrictId)
                .map(r -> new BoxRateRef(r.getId(), r.getRatePerBox(), r.isOdaApplicable(), r.getOdaCharge()));
    }
}
