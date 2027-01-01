package com.courier.modules.customer.application;

import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.CompanyCustomerSequenceRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ForbiddenException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Customer rules, with the repository and audit trail mocked. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();

    @Mock private CustomerRepository repository;
    @Mock private CompanyCustomerSequenceRepository sequenceRepository;
    @Mock private AuditService auditService;

    private CustomerServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new CustomerServiceImpl(repository, sequenceRepository, auditService,
                org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class));
        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.COMPANY_ADMIN);

        when(repository.save(any(Customer.class))).thenAnswer(i -> i.getArgument(0));
        when(repository.isCodeTaken(any(), anyString(), any())).thenReturn(false);
        when(repository.isMobileTaken(any(), anyString(), any())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a blank customer code takes the next number in order")
    void generatesCodeWhenBlank() {
        when(sequenceRepository.nextValue()).thenReturn(1L, 2L, 1000L);

        assertThat(service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null)).getCustomerCode())
                .isEqualTo("AMBX001");
        assertThat(service.create(command(" ", CustomerType.INDIVIDUAL, "9876543211", null)).getCustomerCode())
                .isEqualTo("AMBX002");
        assertThat(service.create(command(null, CustomerType.INDIVIDUAL, "9876543212", null)).getCustomerCode())
                .isEqualTo("AMBX1000");
    }

    @Test
    @DisplayName("a number already typed in by hand is skipped")
    void skipsTakenCode() {
        when(sequenceRepository.nextValue()).thenReturn(1L, 2L);
        when(repository.isCodeTaken(COMPANY, "AMBX001", null)).thenReturn(true);

        assertThat(service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null)).getCustomerCode())
                .isEqualTo("AMBX002");
    }

    @Test
    @DisplayName("a code typed by the user does not use up a number")
    void typedCodeLeavesCounterAlone() {
        service.create(command("OWN1", CustomerType.INDIVIDUAL, "9876543210", null));

        verify(sequenceRepository, never()).advance(any());
    }

    @Test
    @DisplayName("a supplied customer code is normalised and checked for availability")
    void suppliedCodeNormalised() {
        Customer created = service.create(command("cust one", CustomerType.INDIVIDUAL, "9876543210", null));

        assertThat(created.getCustomerCode()).isEqualTo("CUST_ONE");
        verify(repository).isCodeTaken(COMPANY, "CUST_ONE", null);
    }

    @Test
    @DisplayName("a taken customer code is refused")
    void duplicateCodeRejected() {
        when(repository.isCodeTaken(COMPANY, "DUP", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command("DUP", CustomerType.INDIVIDUAL, "9876543210", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a mobile already used in the company is refused")
    void duplicateMobileRejected() {
        when(repository.isMobileTaken(COMPANY, "9876543210", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null)))
                .isInstanceOf(DuplicateResourceException.class);

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("TBB customers of one PAN (a firm's depots) may share a mobile")
    void businessOfSamePanMayShareMobile() {
        when(repository.isMobileTakenOutsidePan(COMPANY, "9876543210", "AAACW1588J", null)).thenReturn(false);

        Customer created = service.create(command("WELMADE-2701", CustomerType.BUSINESS, "9876543210", "27AAACW1588J1ZY"));

        assertThat(created.getMobile()).isEqualTo("9876543210");
        verify(repository, never()).isMobileTaken(any(), anyString(), any());
    }

    @Test
    @DisplayName("a TBB customer cannot take a mobile used by anyone outside its PAN")
    void businessMobileUsedOutsidePanRefused() {
        when(repository.isMobileTakenOutsidePan(COMPANY, "9876543210", "AAACW1588J", null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(command("WELMADE-2702", CustomerType.BUSINESS, "9876543210", "27AAACW1588J1ZY")))
                .isInstanceOf(DuplicateResourceException.class);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("the PAN is the PAN field, else characters 3-12 of the GSTIN")
    void businessPanSource() {
        assertThat(CustomerServiceImpl.businessPan(CustomerType.BUSINESS, "27AAACW1588J1ZY", null)).isEqualTo("AAACW1588J");
        assertThat(CustomerServiceImpl.businessPan(CustomerType.BUSINESS, "27AAACW1588J1ZY", "abcde1234f")).isEqualTo("ABCDE1234F");
        assertThat(CustomerServiceImpl.businessPan(CustomerType.INDIVIDUAL, "27AAACW1588J1ZY", null)).isNull();
    }

    @Test
    @DisplayName("a TBB customer without GST is refused")
    void businessWithoutGstRejected() {
        assertThatThrownBy(() -> service.create(command(null, CustomerType.BUSINESS, "9876543210", null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("GST");

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("a TBB customer with GST is accepted")
    void businessWithGstAccepted() {
        Customer created = service.create(command(null, CustomerType.BUSINESS, "9876543210", "27ABCDE1234F1Z5"));

        assertThat(created.getGstNumber()).isEqualTo("27ABCDE1234F1Z5");
    }

    @Test
    @DisplayName("an individual customer needs no GST")
    void individualWithoutGstAccepted() {
        Customer created = service.create(command(null, CustomerType.INDIVIDUAL, "9876543210", null));

        assertThat(created.getGstNumber()).isNull();
    }

    @Test
    @DisplayName("a foreign customer id is reported as not found")
    void foreignCustomerNotFound() {
        UUID foreign = UUID.randomUUID();
        when(repository.findByIdWithinCompany(foreign, COMPANY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(foreign))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("a stale version on update is refused")
    void staleVersionRejected() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(3L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        UpdateCustomerCommand update = new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 1L, null);

        assertThatThrownBy(() -> service.update(existing.getId(), update))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    @DisplayName("updating a customer's own mobile to itself is not treated as a duplicate")
    void updateExcludesSelfFromMobileCheck() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        UpdateCustomerCommand update = new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null);

        Customer updated = service.update(existing.getId(), update);

        assertThat(updated.getMobile()).isEqualTo("9876500000");
        verify(repository).isMobileTaken(COMPANY, "9876500000", existing.getId());
    }

    @Test
    @DisplayName("update can change the customer code; it is normalised and must be free")
    void updateChangesCode() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer updated = service.update(existing.getId(), updateWithCode("welmade 2701"));

        assertThat(updated.getCustomerCode()).isEqualTo("WELMADE_2701");
        verify(repository).isCodeTaken(COMPANY, "WELMADE_2701", existing.getId());
    }

    @Test
    @DisplayName("update to a code another customer has is refused; blank keeps the code")
    void updateCodeTakenOrBlank() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        when(repository.isCodeTaken(COMPANY, "CUST2", existing.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.update(existing.getId(), updateWithCode("CUST2")))
                .isInstanceOf(DuplicateResourceException.class);
        assertThat(service.update(existing.getId(), updateWithCode("  ")).getCustomerCode()).isEqualTo("CUST1");
    }

    private static UpdateCustomerCommand updateWithCode(String code) {
        return new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, code);
    }

    @Test
    @DisplayName("activating an already-active customer is idempotent")
    void activateIdempotent() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer activated = service.activate(existing.getId());

        assertThat(activated.isActive()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("deactivate then reactivate flips status")
    void deactivateThenActivate() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer deactivated = service.deactivate(existing.getId());
        assertThat(deactivated.getStatus()).isEqualTo(CustomerStatus.INACTIVE);

        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(deactivated));
        Customer reactivated = service.activate(existing.getId());
        assertThat(reactivated.getStatus()).isEqualTo(CustomerStatus.ACTIVE);
    }

    // ---------------------------------------------------------------- rate type

    @Test
    @DisplayName("a customer created without a rate type is priced per kg")
    void createDefaultsRateTypeToPerKg() {
        Customer created = service.create(commandWithRateType(null));

        assertThat(created.getRateType()).isEqualTo(CustomerRateType.PER_KG);
    }

    @Test
    @DisplayName("a customer created per box stays per box")
    void createKeepsPerBox() {
        Customer created = service.create(commandWithRateType(CustomerRateType.PER_BOX));

        assertThat(created.getRateType()).isEqualTo(CustomerRateType.PER_BOX);
    }

    @Test
    @DisplayName("an update without a rate type keeps the current one")
    void updateWithNullRateTypeKeepsCurrent() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        existing.setRateType(CustomerRateType.PER_BOX);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer updated = service.update(existing.getId(), updateWithCode(null));

        assertThat(updated.getRateType()).isEqualTo(CustomerRateType.PER_BOX);
    }

    @Test
    @DisplayName("an update can move a customer to per box")
    void updateChangesRateType() {
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer updated = service.update(existing.getId(), new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null, null, null,
                CustomerRateType.PER_BOX));

        assertThat(updated.getRateType()).isEqualTo(CustomerRateType.PER_BOX);
    }

    // ------------------------------------------------- minimum chargeable weight

    @Test
    @DisplayName("a customer saves its own minimum chargeable weight; an update changes or clears it")
    void minimumChargeableWeightSavedAndCleared() {
        Customer created = service.create(new CreateCustomerCommand(null, CustomerType.INDIVIDUAL, null, "Asha",
                null, "Shah", "9876543210", null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, new java.math.BigDecimal("5.000")));
        assertThat(created.getMinChargeableWeightKg()).isEqualByComparingTo("5.000");

        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        existing.setMinChargeableWeightKg(new java.math.BigDecimal("5.000"));
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        Customer raised = service.update(existing.getId(), new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null, null, null, null,
                new java.math.BigDecimal("25.000")));
        assertThat(raised.getMinChargeableWeightKg()).isEqualByComparingTo("25.000");

        Customer cleared = service.update(existing.getId(), new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null, null, null, null, null));
        assertThat(cleared.getMinChargeableWeightKg()).isNull();
    }

    // ------------------------------------------------- rate type is company-admin-only

    @Test
    @DisplayName("an operator cannot change a customer's rate type")
    void operatorCannotChangeRateType() {
        signedIn(Roles.OPERATOR);
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.update(existing.getId(), updateWithRateType(CustomerRateType.PER_BOX)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only a company admin can change the rate type.");

        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("an operator can update a customer while the rate type is unchanged or not sent")
    void operatorCanUpdateWithSameRateType() {
        signedIn(Roles.OPERATOR);
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        existing.setRateType(CustomerRateType.PER_BOX);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));

        assertThat(service.update(existing.getId(), updateWithRateType(CustomerRateType.PER_BOX)).getRateType())
                .isEqualTo(CustomerRateType.PER_BOX);
        assertThat(service.update(existing.getId(), updateWithRateType(null)).getRateType())
                .isEqualTo(CustomerRateType.PER_BOX);
    }

    @Test
    @DisplayName("an operator cannot create a per-box customer, but can create a per-kg one")
    void operatorCannotCreatePerBox() {
        signedIn(Roles.OPERATOR);

        assertThatThrownBy(() -> service.create(commandWithRateType(CustomerRateType.PER_BOX)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Only a company admin can change the rate type.");
        verify(repository, never()).save(any());

        assertThat(service.create(commandWithRateType(CustomerRateType.PER_KG)).getRateType())
                .isEqualTo(CustomerRateType.PER_KG);
    }

    @Test
    @DisplayName("the customer rate permissions allow setting the rate type without being an admin")
    void ratePermissionAllowsRateType() {
        signedInWith("CUSTOMER_RATE_CREATE");
        assertThat(service.create(commandWithRateType(CustomerRateType.PER_BOX)).getRateType())
                .isEqualTo(CustomerRateType.PER_BOX);

        signedInWith("CUSTOMER_RATE_UPDATE");
        Customer existing = existing("CUST1", "9876500000");
        existing.setVersion(2L);
        when(repository.findByIdWithinCompany(existing.getId(), COMPANY)).thenReturn(Optional.of(existing));
        assertThat(service.update(existing.getId(), updateWithRateType(CustomerRateType.PER_BOX)).getRateType())
                .isEqualTo(CustomerRateType.PER_BOX);
    }

    private static UpdateCustomerCommand updateWithRateType(CustomerRateType rateType) {
        return new UpdateCustomerCommand(
                CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876500000", null, null, null, null, true, true, true,
                null, null, null, null, null, null, null, null, 2L, null, null, null,
                rateType);
    }

    private static void signedInWith(String permission) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "op@acme.example",
                Set.of(Roles.OPERATOR), Set.of(permission), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    // ---------------------------------------------------------------- findOrCreateForBooking

    @Test
    @DisplayName("findOrCreateForBooking reuses an existing customer matched by exact mobile")
    void findOrCreateReusesExisting() {
        Customer existing = existing("CUST1", "9876500000");
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500000")).thenReturn(Optional.of(existing));

        Customer result = service.findOrCreateForBooking("Ramesh Kadam", "9876500000");

        assertThat(result).isSameAs(existing);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("findOrCreateForBooking creates an INDIVIDUAL customer, splitting the name on the first space")
    void findOrCreateCreatesWhenAbsent() {
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500001")).thenReturn(Optional.empty());

        Customer result = service.findOrCreateForBooking("Ramesh Kadam Patil", "9876500001");

        assertThat(result.getCustomerType()).isEqualTo(CustomerType.INDIVIDUAL);
        assertThat(result.getFirstName()).isEqualTo("Ramesh");
        assertThat(result.getLastName()).isEqualTo("Kadam Patil");
        assertThat(result.getMobile()).isEqualTo("9876500001");
        verify(repository).save(any(Customer.class));
    }

    @Test
    @DisplayName("findOrCreateForBooking with a single-word name leaves the surname blank, not guessed")
    void findOrCreateSingleWordName() {
        when(repository.findByCompanyIdAndMobile(COMPANY, "9876500002")).thenReturn(Optional.empty());

        Customer result = service.findOrCreateForBooking("Ramesh", "9876500002");

        assertThat(result.getFirstName()).isEqualTo("Ramesh");
        assertThat(result.getLastName()).isEmpty();
    }

    @Test
    @DisplayName("findOrCreateForBooking writes nothing for a blank mobile")
    void findOrCreateBlankMobileNoOp() {
        Customer result = service.findOrCreateForBooking("Ramesh Kadam", "  ");

        assertThat(result).isNull();
        verify(repository, never()).findByCompanyIdAndMobile(any(), any());
        verify(repository, never()).save(any());
    }

    // ---------------------------------------------------------------- helpers

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(
                CALLER, COMPANY, "admin@legacy.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static CreateCustomerCommand command(String code, CustomerType type, String mobile, String gst) {
        return new CreateCustomerCommand(code, type, null, "Asha", null, "Shah",
                mobile, null, null, gst, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    private static CreateCustomerCommand commandWithRateType(CustomerRateType rateType) {
        return new CreateCustomerCommand(null, CustomerType.INDIVIDUAL, null, "Asha", null, "Shah",
                "9876543210", null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, rateType);
    }

    private static Customer existing(String code, String mobile) {
        Customer customer = Customer.builder()
                .customerCode(code)
                .customerType(CustomerType.INDIVIDUAL)
                .firstName("Asha")
                .lastName("Shah")
                .mobile(mobile)
                .status(CustomerStatus.ACTIVE)
                .build();
        customer.setCompanyId(COMPANY);
        customer.setVersion(0L);
        return customer;
    }
}
