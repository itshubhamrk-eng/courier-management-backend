package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.District;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Box rate use cases. The table has no unique key (rows are soft-deleted and kept), so every
 * write that could make a second live row for a customer + From district + To district first
 * locks the customer row, then looks for the other row with a locking read. Rows without a From
 * district (saved before it existed) never clash with anything: {@code = NULL} matches no row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerBoxRateServiceImpl implements CustomerBoxRateService {

    /** Rate Not Setup: a rate change lets pending TBB shipments be priced (after commit). Optional
     *  so hand-built unit tests keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CustomerRateChangeNotifier rateChanges;

    private void ratesChanged() {
        if (rateChanges != null) {
            rateChanges.ratesChanged();
        }
    }

    private static final String ENTITY = "CustomerBoxRate";
    private static final String READ = "isAuthenticated()";
    /** Owner's rule 2026-12-31: TBB customer box rates are Company Admin's alone. */
    private static final String TBB_ADMIN = com.courier.shared.security.TbbChargeAccess.EXPRESSION;

    private final CustomerBoxRateRepository repository;
    private final CustomerService customerService;
    private final DistrictLookupPort districtLookup;
    private final DistrictService districtService;
    private final StateService stateService;
    private final AuditService auditService;

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public void requireBoxRateCustomer(UUID customerId) {
        requireCompany();
        requireBusinessCustomer(customerId);
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public View create(SaveCommand c) {
        ratesChanged();
        UUID companyId = requireCompany();
        Customer customer = requireBusinessCustomer(c.customerId());
        DistrictLookupPort.DistrictRef from = requireFromDistrict(c.fromDistrictId());
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockCustomer(companyId, customer.getId());
        requireDistrictsFree(companyId, customer.getId(), from, district, null);

        CustomerBoxRate row = newRow(customer.getId(), from.districtId(), district.districtId());
        apply(row, c, true);
        return view(save(row), new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public View update(UUID id, SaveCommand c) {
        ratesChanged();
        UUID companyId = requireCompany();
        CustomerBoxRate row = load(id, companyId);
        if (!row.getCustomerId().equals(c.customerId())) {
            throw new BusinessRuleException("A box rate cannot be moved to another customer.");
        }
        if (c.expectedVersion() != null && !Objects.equals(row.getVersion(), c.expectedVersion())) {
            throw new ObjectOptimisticLockingFailureException(CustomerBoxRate.class, row.getId());
        }
        requireBusinessCustomer(row.getCustomerId());
        DistrictLookupPort.DistrictRef from = requireFromDistrict(c.fromDistrictId());
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockCustomer(companyId, row.getCustomerId());
        requireDistrictsFree(companyId, row.getCustomerId(), from, district, row.getId());

        row.setFromDistrictId(from.districtId());
        row.setDistrictId(district.districtId());
        apply(row, c, true);
        return view(save(row), new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public UpsertOutcome upsert(SaveCommand c) {
        ratesChanged();
        UUID companyId = requireCompany();
        Customer customer = requireBusinessCustomer(c.customerId());
        DistrictLookupPort.DistrictRef from = requireFromDistrict(c.fromDistrictId());
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockCustomer(companyId, customer.getId());

        Optional<CustomerBoxRate> existing = repository
                .lockByCustomerAndDistricts(companyId, customer.getId(), from.districtId(), district.districtId())
                .stream().findFirst();
        CustomerBoxRate row = existing.orElseGet(
                () -> newRow(customer.getId(), from.districtId(), district.districtId()));
        apply(row, c, false);
        save(row);
        return existing.isPresent() ? UpsertOutcome.UPDATED : UpsertOutcome.CREATED;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(TBB_ADMIN)
    public List<View> list(UUID customerId, UUID fromDistrictId) {
        UUID companyId = requireCompany();
        Customer customer = customerService.getById(customerId);
        Names names = new Names();
        List<CustomerBoxRate> rows = fromDistrictId == null
                ? repository.findByCustomer(companyId, customer.getId())
                : repository.findByCustomerAndFromDistrict(companyId, customer.getId(), fromDistrictId);
        Comparator<String> byName = Comparator.nullsLast(String::compareToIgnoreCase);
        return rows.stream()
                .map(r -> view(r, names))
                .sorted(Comparator.comparing(View::fromDistrictName, byName)
                        .thenComparing(View::districtName, byName))
                .toList();
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public void delete(UUID id) {
        UUID companyId = requireCompany();
        CustomerBoxRate row = load(id, companyId);
        row.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        repository.saveAndFlush(row);
        log.info("Customer box rate {} deleted in company {} by {}", id, companyId, actor());
        audit(AuditAction.CUSTOMER_BOX_RATE_DELETED, row);
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public View activate(UUID id) {
        ratesChanged();
        UUID companyId = requireCompany();
        CustomerBoxRate row = load(id, companyId);
        if (row.isActive()) {
            return view(row, new Names());
        }
        DistrictLookupPort.DistrictRef district = requireDistrict(row.getDistrictId());
        lockCustomer(companyId, row.getCustomerId());
        if (row.getFromDistrictId() != null) {
            DistrictLookupPort.DistrictRef from = districtLookup.findDistrict(row.getFromDistrictId())
                    .orElseThrow(() -> new BusinessRuleException("No such district: " + row.getFromDistrictId()));
            requireDistrictsFree(companyId, row.getCustomerId(), from, district, row.getId());
        }
        row.activate();
        CustomerBoxRate saved = repository.saveAndFlush(row);
        audit(AuditAction.CUSTOMER_BOX_RATE_ACTIVATED, saved);
        return view(saved, new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(TBB_ADMIN)
    public View deactivate(UUID id) {
        CustomerBoxRate row = load(id, requireCompany());
        if (!row.isActive()) {
            return view(row, new Names());
        }
        row.deactivate();
        CustomerBoxRate saved = repository.saveAndFlush(row);
        audit(AuditAction.CUSTOMER_BOX_RATE_DEACTIVATED, saved);
        return view(saved, new Names());
    }

    // ------------------------------------------------------------------ helpers

    private static CustomerBoxRate newRow(UUID customerId, UUID fromDistrictId, UUID districtId) {
        return CustomerBoxRate.builder().customerId(customerId).fromDistrictId(fromDistrictId)
                .districtId(districtId).build();
    }

    /** @param defaultOda whether a null ODA field resets to the default rather than keeping the row's value */
    private static void apply(CustomerBoxRate row, SaveCommand c, boolean defaultOda) {
        row.setRatePerBox(c.ratePerBox());
        if (c.odaApplicable() != null || defaultOda) {
            row.setOdaApplicable(c.odaApplicable() == null || c.odaApplicable());
        }
        if (c.odaCharge() != null) {
            row.setOdaCharge(c.odaCharge());
        } else if (defaultOda) {
            row.setOdaCharge(CustomerBoxRate.DEFAULT_ODA_CHARGE);
        }
        row.applyInvariants();
    }

    /** Flushes before auditing: recording switches the company binding (see PricingZoneServiceImpl.activate). */
    private CustomerBoxRate save(CustomerBoxRate row) {
        CustomerBoxRate saved = repository.saveAndFlush(row);
        log.info("Customer box rate {} saved for customer {} by {}", saved.getId(), saved.getCustomerId(), actor());
        audit(AuditAction.CUSTOMER_BOX_RATE_SAVED, saved);
        return saved;
    }

    private void audit(AuditAction action, CustomerBoxRate row) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("customerId", row.getCustomerId().toString());
        if (row.getFromDistrictId() != null) {
            details.put("fromDistrictId", row.getFromDistrictId().toString());
        }
        details.put("districtId", row.getDistrictId().toString());
        details.put("ratePerBox", row.getRatePerBox().toPlainString());
        auditService.record(action, ENTITY, row.getId(), details);
    }

    private Customer requireBusinessCustomer(UUID customerId) {
        if (customerId == null) {
            throw new BusinessRuleException("A customer is required.");
        }
        Customer customer = customerService.getById(customerId);
        if (customer.getCustomerType() != CustomerType.BUSINESS) {
            throw new BusinessRuleException("Box rates are for TBB customers; %s is an individual customer."
                    .formatted(customer.displayName()));
        }
        return customer;
    }

    private DistrictLookupPort.DistrictRef requireDistrict(UUID districtId) {
        return requireDistrict(districtId, "A destination district is required.", "a destination");
    }

    private DistrictLookupPort.DistrictRef requireFromDistrict(UUID districtId) {
        return requireDistrict(districtId, "A From district is required.", "a From district");
    }

    private DistrictLookupPort.DistrictRef requireDistrict(UUID districtId, String missing, String usedAs) {
        if (districtId == null) {
            throw new BusinessRuleException(missing);
        }
        DistrictLookupPort.DistrictRef district = districtLookup.findDistrict(districtId)
                .orElseThrow(() -> new BusinessRuleException("No such district: " + districtId));
        if (!district.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as %s.".formatted(district.code(), usedAs));
        }
        return district;
    }

    private void lockCustomer(UUID companyId, UUID customerId) {
        repository.lockCustomer(companyId, customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Customer", customerId));
    }

    private void requireDistrictsFree(UUID companyId, UUID customerId, DistrictLookupPort.DistrictRef from,
                                      DistrictLookupPort.DistrictRef district, UUID excludeId) {
        boolean taken = repository
                .lockByCustomerAndDistricts(companyId, customerId, from.districtId(), district.districtId())
                .stream().anyMatch(r -> !r.getId().equals(excludeId));
        if (taken) {
            throw new DuplicateResourceException("%s already has a box rate from %s for this customer."
                    .formatted(district.name(), from.name()));
        }
    }

    private CustomerBoxRate load(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private View view(CustomerBoxRate r, Names names) {
        Optional<District> district = names.district(r.getDistrictId());
        String fromName = r.getFromDistrictId() == null ? null
                : names.district(r.getFromDistrictId()).map(District::getName).orElse(null);
        return new View(r.getId(), r.getCustomerId(), r.getFromDistrictId(), fromName, r.getDistrictId(),
                district.map(District::getName).orElse(null),
                district.map(d -> names.state(d.getStateId())).orElse(null),
                r.getRatePerBox(), r.isOdaApplicable(), r.getOdaCharge(), r.getStatus().name(), r.getVersion());
    }

    /** Per-call memo, so a list does not look the same state up once per row. */
    private final class Names {
        private final Map<UUID, String> states = new HashMap<>();

        Optional<District> district(UUID id) {
            try {
                return Optional.of(districtService.getById(id));
            } catch (ResourceNotFoundException e) {
                return Optional.empty();
            }
        }

        String state(UUID id) {
            return states.computeIfAbsent(id, k -> {
                try {
                    return stateService.getById(k).getName();
                } catch (ResourceNotFoundException e) {
                    return null;
                }
            });
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Box rates belong to a company."));
    }

    private String actor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }
}
