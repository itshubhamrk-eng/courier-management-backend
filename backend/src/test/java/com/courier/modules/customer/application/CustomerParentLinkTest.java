package com.courier.modules.customer.application;

import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.CompanyCustomerSequenceRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Parent / child links between business customers. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerParentLinkTest {

    private static final UUID COMPANY = UUID.randomUUID();

    @Mock private CustomerRepository repository;
    @Mock private CompanyCustomerSequenceRepository sequenceRepository;
    @Mock private AuditService auditService;

    private CustomerServiceImpl service;
    private final Map<UUID, Customer> stored = new HashMap<>();

    @BeforeEach
    void setUp() {
        service = new CustomerServiceImpl(repository, sequenceRepository, auditService, mock(ApplicationEventPublisher.class));
        CompanyContext.setCompanyId(COMPANY);
        AuthenticatedUser principal = new AuthenticatedUser(
                UUID.randomUUID(), COMPANY, "admin@test", Set.of(Roles.COMPANY_ADMIN), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));

        when(repository.save(any(Customer.class))).thenAnswer(i -> {
            Customer c = i.getArgument(0);
            if (c.getId() == null) {
                c.setId(UUID.randomUUID());
            }
            stored.put(c.getId(), c);
            return c;
        });
        when(repository.saveAll(any())).thenAnswer(i -> {
            List<Customer> out = new ArrayList<>();
            for (Customer c : (Iterable<Customer>) i.getArgument(0)) {
                stored.put(c.getId(), c);
                out.add(c);
            }
            return out;
        });
        when(repository.findByIdWithinCompany(any(), any()))
                .thenAnswer(i -> Optional.ofNullable(stored.get((UUID) i.getArgument(0))));
        when(repository.findAllByParentCustomerId(any())).thenAnswer(i -> stored.values().stream()
                .filter(c -> i.getArgument(0).equals(c.getParentCustomerId())).toList());
        when(repository.existsByParentCustomerId(any())).thenAnswer(i -> stored.values().stream()
                .anyMatch(c -> i.getArgument(0).equals(c.getParentCustomerId())));
        when(repository.isCodeTaken(any(), anyString(), any())).thenReturn(false);
        when(repository.isMobileTaken(any(), anyString(), any())).thenReturn(false);
        when(repository.isMobileTakenOutsidePan(any(), anyString(), anyString(), any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void createWithParentLinksBusinessCustomers() {
        Customer parent = business("Head Office");

        Customer child = service.create(create(CustomerType.BUSINESS, "Depot", parent.getId()));

        assertThat(child.getParentCustomerId()).isEqualTo(parent.getId());
    }

    @Test
    void individualCannotHaveParent() {
        Customer parent = business("Head Office");

        assertThatThrownBy(() -> service.create(create(CustomerType.INDIVIDUAL, "Asha", parent.getId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a business customer can have a parent.");
    }

    @Test
    void individualCannotBeParent() {
        Customer person = individual("Asha");

        assertThatThrownBy(() -> service.create(create(CustomerType.BUSINESS, "Depot", person.getId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a business customer can be a parent.");
    }

    @Test
    void selfParentRefused() {
        Customer self = business("Head Office");

        assertThatThrownBy(() -> service.update(self.getId(), update(self, self.getId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A customer cannot be its own parent.");
    }

    @Test
    void childWithChildrenCannotGetParent() {
        Customer top = business("Group");
        Customer middle = business("Head Office");
        Customer leaf = business("Depot");
        leaf.setParentCustomerId(middle.getId());

        assertThatThrownBy(() -> service.update(middle.getId(), update(middle, top.getId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Head Office already has child customers, so it cannot be given a parent.");
    }

    @Test
    void parentWithParentCannotHaveChildren() {
        Customer top = business("Group");
        Customer middle = business("Head Office");
        middle.setParentCustomerId(top.getId());
        Customer leaf = business("Depot");

        assertThatThrownBy(() -> service.addChildren(middle.getId(), List.of(leaf.getId())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Head Office already has a parent, so it cannot have child customers.");
    }

    @Test
    void addChildrenMovesFromOtherParentAndIsAllOrNone() {
        Customer parent = business("Head Office");
        Customer other = business("Other Office");
        Customer a = business("Depot A");
        Customer b = business("Depot B");
        b.setParentCustomerId(other.getId());
        Customer person = individual("Asha");

        assertThatThrownBy(() -> service.addChildren(parent.getId(), List.of(a.getId(), b.getId(), person.getId())))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(a.getParentCustomerId()).isNull();
        assertThat(b.getParentCustomerId()).isEqualTo(other.getId());
        verify(repository, never()).saveAll(any());

        List<Customer> children = service.addChildren(parent.getId(), List.of(a.getId(), b.getId()));

        assertThat(children).extracting(Customer::getParentCustomerId).containsOnly(parent.getId());
        assertThat(service.children(parent.getId())).hasSize(2);
    }

    @Test
    void removeChildClearsLink() {
        Customer parent = business("Head Office");
        Customer child = business("Depot");
        child.setParentCustomerId(parent.getId());
        Customer stranger = business("Elsewhere");

        service.removeChild(parent.getId(), child.getId());

        assertThat(child.getParentCustomerId()).isNull();
        assertThatThrownBy(() -> service.removeChild(parent.getId(), stranger.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void groupIdsIncludesParentEvenWithoutChildren() {
        Customer parent = business("Head Office");
        assertThat(service.groupIds(parent.getId())).containsExactly(parent.getId());

        Customer child = business("Depot");
        child.setParentCustomerId(parent.getId());
        assertThat(service.groupIds(parent.getId())).containsExactlyInAnyOrder(parent.getId(), child.getId());
    }

    @Test
    void groupIdsForUnknownIdIsJustThatId() {
        UUID unknown = UUID.randomUUID();

        assertThat(service.groupIds(unknown)).containsExactly(unknown);
    }

    @Test
    void cannotTurnIndividualWhileLinked() {
        Customer parent = business("Head Office");
        Customer child = business("Depot");
        child.setParentCustomerId(parent.getId());

        UpdateCustomerCommand toIndividual = new UpdateCustomerCommand(CustomerType.INDIVIDUAL, null,
                "Head", null, "Office", parent.getMobile(), null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service.update(parent.getId(), toIndividual))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Remove this customer's parent or child links before making it an individual.");
    }

    @Test
    void updateWithNullParentUnlinks() {
        Customer parent = business("Head Office");
        Customer child = business("Depot");
        child.setParentCustomerId(parent.getId());

        Customer saved = service.update(child.getId(), update(child, null));

        assertThat(saved.getParentCustomerId()).isNull();
    }

    // ------------------------------------------------------------------ fixtures

    private Customer business(String name) {
        return put(Customer.builder().customerType(CustomerType.BUSINESS).companyName(name)
                .firstName(name).lastName("").gstNumber("27AAPFU0939F1ZV"));
    }

    private Customer individual(String name) {
        return put(Customer.builder().customerType(CustomerType.INDIVIDUAL).firstName(name).lastName("Shah"));
    }

    private Customer put(Customer.CustomerBuilder builder) {
        Customer c = builder.customerCode("C" + stored.size()).mobile("98765432" + (10 + stored.size()))
                .status(CustomerStatus.ACTIVE).build();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        stored.put(c.getId(), c);
        return c;
    }

    private static CreateCustomerCommand create(CustomerType type, String name, UUID parentId) {
        boolean business = type == CustomerType.BUSINESS;
        return new CreateCustomerCommand(null, type, business ? name : null, name, null, "Shah",
                "9123456789", null, null, business ? "29AAGCB7383J1Z4" : null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, parentId);
    }

    private static UpdateCustomerCommand update(Customer c, UUID parentId) {
        return new UpdateCustomerCommand(c.getCustomerType(), c.getCompanyName(), c.getFirstName(), null,
                c.getLastName(), c.getMobile(), null, null, c.getGstNumber(), null, true, true, true,
                null, null, null, null, null, null, null, null, null, null, null, parentId);
    }
}
