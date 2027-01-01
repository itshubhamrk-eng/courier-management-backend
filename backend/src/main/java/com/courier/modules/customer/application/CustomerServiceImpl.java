package com.courier.modules.customer.application;

import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.CompanyCustomerSequenceRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerCriteria;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerSpecifications;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Customer use cases. Per-method {@code @PreAuthorize} gates by JWT role tier — see
 * {@link CustomerService} for the audiences. Company isolation is the project's two
 * layers: the Hibernate filter, plus {@code findByIdWithinCompany} on every single-row
 * load, so a foreign customer id returns 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerServiceImpl implements CustomerService {

    private static final String ENTITY = "Customer";
    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String WRITERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "')";
    private static final String LIFECYCLE = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "')";
    private static final String READERS = "isAuthenticated()";

    private static final String CODE_PREFIX = "AMBX";

    private final CustomerRepository repository;
    private final CompanyCustomerSequenceRepository sequenceRepository;
    private final AuditService auditService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    // ------------------------------------------------------------------- create

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('CUSTOMER_CREATE')")
    public Customer create(CreateCustomerCommand command) {
        UUID companyId = requireCompany();
        if (command.rateType() != null && command.rateType() != CustomerRateType.PER_KG) {
            requireMaySetRateType("CUSTOMER_RATE_CREATE");
        }

        String code = Customer.normaliseCode(command.customerCode());
        if (code == null) {
            code = nextCustomerCode(companyId);
        } else {
            requireCodeAvailable(companyId, code, null);
        }
        requireMobileAvailable(companyId, trimOrNull(command.mobile()), null,
                businessPan(command.customerType(), command.gstNumber(), command.panNumber()));

        Customer customer = Customer.builder()
                .customerCode(code)
                .customerType(command.customerType())
                .companyName(command.companyName())
                .firstName(command.firstName())
                .middleName(command.middleName())
                .lastName(command.lastName())
                .mobile(command.mobile())
                .alternateMobile(command.alternateMobile())
                .email(command.email())
                .gstNumber(command.gstNumber())
                .panNumber(command.panNumber())
                .whatsappEnabled(command.whatsappEnabled() == null || command.whatsappEnabled())
                .smsEnabled(command.smsEnabled() == null || command.smsEnabled())
                .emailEnabled(command.emailEnabled() == null || command.emailEnabled())
                .contactPerson(command.contactPerson())
                .defaultPaymentMode(command.defaultPaymentMode())
                .billingFrequency(command.billingFrequency())
                .billingAddressLine1(command.billingAddressLine1())
                .billingAddressLine2(command.billingAddressLine2())
                .billingCity(command.billingCity())
                .billingState(command.billingState())
                .billingPincode(command.billingPincode())
                .cft(command.cft())
                .minChargeableWeightKg(command.minChargeableWeightKg())
                .rateType(command.rateType() == null ? CustomerRateType.PER_KG : command.rateType())
                .status(CustomerStatus.ACTIVE)
                .build();

        customer.applyInvariants();
        linkToParent(customer, command.parentCustomerId(), companyId);
        Customer saved = repository.save(customer);

        log.info("Customer {} ({}) created in company {} by {}",
                saved.getCustomerCode(), saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.CUSTOMER_CREATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode(), "customerType", saved.getCustomerType().name()));
        eventPublisher.publishEvent(new com.courier.modules.customer.application.event.CustomerEvent.CustomerCreated(
                saved.getId(), companyId, saved.getCustomerType(), java.time.Instant.now()));

        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('CUSTOMER_UPDATE') or hasAuthority('SHIPMENT_CREATE')")
    public Customer findOrCreateForBooking(String fullName, String mobile) {
        String trimmedMobile = trimOrNull(mobile);
        if (trimmedMobile == null || trimmedMobile.isBlank()) {
            return null;
        }
        UUID companyId = requireCompany();
        return repository.findByCompanyIdAndMobile(companyId, trimmedMobile)
                .orElseGet(() -> create(quickCreateCommand(fullName, trimmedMobile)));
    }

    /** The rate type decides how the customer is charged, so like other rate settings it
     *  is for a company admin (or a holder of the matching customer-rate permission). */
    private static void requireMaySetRateType(String permission) {
        var user = SecurityUtils.requireCurrentUser();
        if (!user.hasRole(Roles.COMPANY_ADMIN) && !user.permissions().contains(permission)) {
            throw new ForbiddenException("Only a company admin can change the rate type.");
        }
    }

    /** Splits a single free-text booking name into first/last on the first space — the
     *  best a counter-typed "Ramesh Kadam" string offers; {@code lastName} stays blank
     *  (the column is {@code NOT NULL}, not "required non-empty") rather than guessed. */
    private CreateCustomerCommand quickCreateCommand(String fullName, String mobile) {
        String name = trimOrNull(fullName);
        String firstName = name == null ? mobile : name;
        String lastName = "";
        if (name != null) {
            int space = name.indexOf(' ');
            if (space > 0) {
                firstName = name.substring(0, space);
                lastName = name.substring(space + 1).trim();
            }
        }
        return new CreateCustomerCommand(null, CustomerType.INDIVIDUAL, null,
                firstName, null, lastName, mobile, null, null, null, null,
                null, null, null,
                null, null, null, null, null, null, null, null);
    }

    /**
     * The company's next code in order: AMBX001, AMBX002 ... AMBX999, AMBX1000. A number
     * someone already typed in by hand is skipped.
     */
    private String nextCustomerCode(UUID companyId) {
        String candidate;
        do {
            sequenceRepository.advance(TimeOrderedUuid.toBytes(companyId));
            candidate = "%s%03d".formatted(CODE_PREFIX, sequenceRepository.nextValue());
        } while (repository.isCodeTaken(companyId, candidate, null));
        return candidate;
    }

    // ------------------------------------------------------------------- update

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('CUSTOMER_UPDATE')")
    public Customer update(UUID id, UpdateCustomerCommand command) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        requireCurrentVersion(customer, command.expectedVersion());
        if (command.rateType() != null && command.rateType() != customer.getRateType()) {
            requireMaySetRateType("CUSTOMER_RATE_UPDATE");
        }

        String mobile = trimOrNull(command.mobile());
        requireMobileAvailable(companyId, mobile, id,
                businessPan(command.customerType(), command.gstNumber(), command.panNumber()));

        String newCode = Customer.normaliseCode(command.customerCode());
        if (newCode != null && !newCode.equals(customer.getCustomerCode())) {
            requireCodeAvailable(companyId, newCode, id);
        }

        Map<String, Object> before = snapshot(customer);

        if (newCode != null) {
            customer.setCustomerCode(newCode);
        }
        customer.setCustomerType(command.customerType());
        customer.setCompanyName(command.companyName());
        customer.setFirstName(command.firstName());
        customer.setMiddleName(command.middleName());
        customer.setLastName(command.lastName());
        customer.setMobile(command.mobile());
        customer.setAlternateMobile(command.alternateMobile());
        customer.setEmail(command.email());
        customer.setGstNumber(command.gstNumber());
        customer.setPanNumber(command.panNumber());
        customer.setWhatsappEnabled(command.whatsappEnabled());
        customer.setSmsEnabled(command.smsEnabled());
        customer.setEmailEnabled(command.emailEnabled());
        customer.setContactPerson(command.contactPerson());
        customer.setDefaultPaymentMode(command.defaultPaymentMode());
        customer.setBillingFrequency(command.billingFrequency());
        customer.setBillingAddressLine1(command.billingAddressLine1());
        customer.setBillingAddressLine2(command.billingAddressLine2());
        customer.setBillingCity(command.billingCity());
        customer.setBillingState(command.billingState());
        customer.setBillingPincode(command.billingPincode());
        customer.setCft(command.cft());
        customer.setMinChargeableWeightKg(command.minChargeableWeightKg());
        if (command.rateType() != null) {
            customer.setRateType(command.rateType());
        }

        customer.applyInvariants();
        if (customer.getCustomerType() != CustomerType.BUSINESS
                && (customer.getParentCustomerId() != null || repository.existsByParentCustomerId(id))) {
            throw new BusinessRuleException(
                    "Remove this customer's parent or child links before making it an individual.");
        }
        linkToParent(customer, command.parentCustomerId(), companyId);
        Customer saved = repository.save(customer);

        Map<String, Object> changes = changeDetails(before, snapshot(saved));
        log.info("Customer {} updated in company {} by {} ({} field(s))",
                saved.getCustomerCode(), companyId, currentActor(), changes.size());
        auditService.record(AuditAction.CUSTOMER_UPDATED, ENTITY, saved.getId(), changes);

        return saved;
    }

    // -------------------------------------------------------------------- reads

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Customer getById(UUID id) {
        return loadOrThrow(id, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Page<Customer> search(CustomerCriteria criteria, Pageable pageable) {
        CustomerCriteria safe = criteria == null ? CustomerCriteria.none() : criteria;
        return repository.findAll(CustomerSpecifications.matching(safe), pageable);
    }

    // ------------------------------------------------------------ parent links

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Customer> children(UUID parentId) {
        loadOrThrow(parentId, requireCompany());
        return repository.findAllByParentCustomerId(parentId);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('CUSTOMER_UPDATE')")
    public List<Customer> addChildren(UUID parentId, List<UUID> childIds) {
        UUID companyId = requireCompany();
        Customer parent = loadOrThrow(parentId, companyId);
        List<Customer> children = new ArrayList<>();
        for (UUID childId : new LinkedHashSet<>(childIds == null ? List.<UUID>of() : childIds)) {
            Customer child = loadOrThrow(childId, companyId);
            validateLink(child, parent);
            children.add(child);
        }
        children.forEach(c -> c.setParentCustomerId(parentId));
        List<Customer> saved = repository.saveAll(children);
        auditService.record(AuditAction.CUSTOMER_UPDATED, ENTITY, parentId,
                Map.of("childrenAdded", saved.stream().map(Customer::getCustomerCode).toList()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITERS + " or hasAuthority('CUSTOMER_UPDATE')")
    public void removeChild(UUID parentId, UUID childId) {
        UUID companyId = requireCompany();
        loadOrThrow(parentId, companyId);
        Customer child = loadOrThrow(childId, companyId);
        if (!parentId.equals(child.getParentCustomerId())) {
            throw new ResourceNotFoundException("Child customer", childId);
        }
        child.setParentCustomerId(null);
        repository.save(child);
        auditService.record(AuditAction.CUSTOMER_UPDATED, ENTITY, parentId,
                Map.of("childRemoved", child.getCustomerCode()));
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<UUID> groupIds(UUID parentId) {
        List<UUID> ids = new ArrayList<>();
        ids.add(parentId);
        repository.findAllByParentCustomerId(parentId).forEach(c -> ids.add(c.getId()));
        return ids;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public List<Customer> parents() {
        return repository.findAllParents();
    }

    /** Sets (or, for null, clears) a customer's parent after checking every link rule. */
    private void linkToParent(Customer child, UUID parentId, UUID companyId) {
        if (parentId == null) {
            child.setParentCustomerId(null);
            return;
        }
        if (parentId.equals(child.getId())) {
            throw new BusinessRuleException("A customer cannot be its own parent.");
        }
        validateLink(child, loadOrThrow(parentId, companyId));
        child.setParentCustomerId(parentId);
    }

    private void validateLink(Customer child, Customer parent) {
        if (child.getId() != null && child.getId().equals(parent.getId())) {
            throw new BusinessRuleException("A customer cannot be its own parent.");
        }
        if (child.getCustomerType() != CustomerType.BUSINESS) {
            throw new BusinessRuleException("Only a business customer can have a parent.");
        }
        if (parent.getCustomerType() != CustomerType.BUSINESS) {
            throw new BusinessRuleException("Only a business customer can be a parent.");
        }
        if (parent.getParentCustomerId() != null) {
            throw new BusinessRuleException(parent.displayName()
                    + " already has a parent, so it cannot have child customers.");
        }
        if (child.getId() != null && repository.existsByParentCustomerId(child.getId())) {
            throw new BusinessRuleException(child.displayName()
                    + " already has child customers, so it cannot be given a parent.");
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    @Transactional
    @PreAuthorize(LIFECYCLE + " or hasAuthority('CUSTOMER_UPDATE')")
    public Customer activate(UUID id) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        if (customer.isActive()) {
            return customer;
        }
        customer.activate();
        Customer saved = repository.save(customer);
        auditService.record(AuditAction.CUSTOMER_ACTIVATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode()));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(LIFECYCLE + " or hasAuthority('CUSTOMER_UPDATE')")
    public Customer deactivate(UUID id) {
        UUID companyId = requireCompany();
        Customer customer = loadOrThrow(id, companyId);
        if (!customer.isActive()) {
            return customer;
        }
        customer.deactivate();
        Customer saved = repository.save(customer);
        auditService.record(AuditAction.CUSTOMER_DEACTIVATED, ENTITY, saved.getId(),
                Map.of("customerCode", saved.getCustomerCode()));
        return saved;
    }

    // -------------------------------------------------------------------- helpers

    Customer loadOrThrow(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private void requireCodeAvailable(UUID companyId, String code, UUID excludeId) {
        if (repository.isCodeTaken(companyId, code, excludeId)) {
            throw new DuplicateResourceException(ENTITY, "customerCode", code);
        }
    }

    /**
     * Mobile is unique within the company, except that business (TBB) customers of one PAN —
     * the depots of one firm — may share a number. {@code pan} is null for anyone else.
     */
    private void requireMobileAvailable(UUID companyId, String mobile, UUID excludeId, String pan) {
        if (mobile == null) {
            return;
        }
        boolean taken = pan == null
                ? repository.isMobileTaken(companyId, mobile, excludeId)
                : repository.isMobileTakenOutsidePan(companyId, mobile, pan, excludeId);
        if (taken) {
            throw new DuplicateResourceException(ENTITY, "mobile", mobile);
        }
    }

    /** A business customer's PAN: its PAN field, else characters 3-12 of its GSTIN. */
    static String businessPan(CustomerType type, String gstNumber, String panNumber) {
        if (type != CustomerType.BUSINESS) {
            return null;
        }
        if (panNumber != null && !panNumber.isBlank()) {
            return panNumber.trim().toUpperCase();
        }
        if (gstNumber != null && gstNumber.trim().length() >= 12) {
            return gstNumber.trim().toUpperCase().substring(2, 12);
        }
        return null;
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Customers belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }

    private void requireCurrentVersion(Customer customer, Long expectedVersion) {
        if (expectedVersion == null) {
            return;
        }
        if (!Objects.equals(customer.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Customer.class, customer.getId());
        }
    }

    private static String trimOrNull(String value) {
        return value == null ? null : value.trim();
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }

    private Map<String, Object> snapshot(Customer c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("customerCode", c.getCustomerCode());
        v.put("customerType", c.getCustomerType() == null ? null : c.getCustomerType().name());
        v.put("companyName", c.getCompanyName());
        v.put("firstName", c.getFirstName());
        v.put("middleName", c.getMiddleName());
        v.put("lastName", c.getLastName());
        v.put("mobile", c.getMobile());
        v.put("alternateMobile", c.getAlternateMobile());
        v.put("email", c.getEmail());
        v.put("gstNumber", c.getGstNumber());
        v.put("panNumber", c.getPanNumber());
        v.put("contactPerson", c.getContactPerson());
        v.put("defaultPaymentMode", c.getDefaultPaymentMode() == null ? null : c.getDefaultPaymentMode().name());
        v.put("billingFrequency", c.getBillingFrequency() == null ? null : c.getBillingFrequency().name());
        v.put("cft", c.getCft() == null ? null : c.getCft().stripTrailingZeros().toPlainString());
        v.put("rateType", c.getRateType().name());
        v.put("minChargeableWeightKg", c.getMinChargeableWeightKg() == null ? null
                : c.getMinChargeableWeightKg().stripTrailingZeros().toPlainString());
        v.put("billingAddress", String.join(", ",
                java.util.stream.Stream.of(c.getBillingAddressLine1(), c.getBillingAddressLine2(), c.getBillingCity(),
                        c.getBillingState(), c.getBillingPincode()).filter(java.util.Objects::nonNull).toList()));
        return v;
    }

    private Map<String, Object> changeDetails(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> changes = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : after.entrySet()) {
            Object previous = before.get(entry.getKey());
            if (!Objects.equals(previous, entry.getValue())) {
                changes.put(entry.getKey(), entry.getValue());
            }
        }
        return changes;
    }
}
