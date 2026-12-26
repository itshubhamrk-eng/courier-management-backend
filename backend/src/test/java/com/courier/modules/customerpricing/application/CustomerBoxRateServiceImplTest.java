package com.courier.modules.customerpricing.application;

import com.courier.modules.customer.application.CustomerService;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.SaveCommand;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.UpsertOutcome;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.View;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.customerpricing.domain.ZoneStatus;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.State;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CustomerBoxRateServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID OTHER_CUSTOMER = UUID.randomUUID();
    private static final UUID INDIVIDUAL = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID GOA = UUID.randomUUID();
    private static final UUID KOLHAPUR = UUID.randomUUID();
    private static final UUID MUMBAI = UUID.randomUUID();
    private static final UUID STATE = UUID.randomUUID();

    @Mock CustomerBoxRateRepository repository;
    @Mock CustomerService customerService;
    @Mock DistrictLookupPort districtLookup;
    @Mock DistrictService districtService;
    @Mock StateService stateService;
    @Mock AuditService auditService;

    private CustomerBoxRateServiceImpl service;
    /** Stands in for the table, soft-deleted rows included. */
    private final List<CustomerBoxRate> table = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CustomerBoxRateServiceImpl(repository, customerService, districtLookup,
                districtService, stateService, auditService);
        stubCustomer(CUSTOMER, CustomerType.BUSINESS, "Jockey");
        stubCustomer(OTHER_CUSTOMER, CustomerType.BUSINESS, "Beta");
        stubCustomer(INDIVIDUAL, CustomerType.INDIVIDUAL, "Asha");
        stubDistrict(PUNE, "Pune");
        stubDistrict(GOA, "North Goa");
        stubDistrict(KOLHAPUR, "Kolhapur");
        stubDistrict(MUMBAI, "Mumbai");
        State state = mock(State.class);
        when(state.getName()).thenReturn("Maharashtra");
        when(stateService.getById(STATE)).thenReturn(state);

        when(repository.lockCustomer(any(), any())).thenReturn(Optional.of(new byte[16]));
        when(repository.saveAndFlush(any())).thenAnswer(i -> {
            CustomerBoxRate row = i.getArgument(0);
            if (!table.contains(row)) {
                table.add(row);
            }
            return row;
        });
        // Like SQL: a null From district (= NULL) matches no row.
        when(repository.lockByCustomerAndDistricts(any(), any(), any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getCustomerId().equals(i.getArgument(1))
                        && i.getArgument(2) != null && i.getArgument(2).equals(r.getFromDistrictId())
                        && r.getDistrictId().equals(i.getArgument(3)))
                .toList());
        when(repository.findByCustomer(any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getCustomerId().equals(i.getArgument(1))).toList());
        when(repository.findByCustomerAndFromDistrict(any(), any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getCustomerId().equals(i.getArgument(1))
                        && i.getArgument(2) != null && i.getArgument(2).equals(r.getFromDistrictId()))
                .toList());
        when(repository.findByIdWithinCompany(any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private java.util.stream.Stream<CustomerBoxRate> live() {
        return table.stream().filter(r -> !r.isDeleted());
    }

    private void stubCustomer(UUID id, CustomerType type, String name) {
        Customer c = mock(Customer.class);
        when(c.getId()).thenReturn(id);
        when(c.getCustomerType()).thenReturn(type);
        when(c.displayName()).thenReturn(name);
        when(customerService.getById(id)).thenReturn(c);
    }

    private void stubDistrict(UUID id, String name) {
        when(districtLookup.findDistrict(id))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(id, name, name, true)));
        District district = mock(District.class);
        when(district.getName()).thenReturn(name);
        when(district.getStateId()).thenReturn(STATE);
        when(districtService.getById(id)).thenReturn(district);
    }

    /** From Kolhapur. */
    private static SaveCommand command(UUID customer, UUID district, String rate) {
        return command(customer, KOLHAPUR, district, rate);
    }

    private static SaveCommand command(UUID customer, UUID from, UUID district, String rate) {
        return new SaveCommand(customer, from, district, rate == null ? null : new BigDecimal(rate), null, null,
                null);
    }

    @Test
    void createSavesRow() {
        View view = service.create(command(CUSTOMER, PUNE, "300"));

        assertThat(view.ratePerBox()).isEqualByComparingTo("300");
        assertThat(view.odaApplicable()).isTrue();
        assertThat(view.odaCharge()).isEqualByComparingTo("250");
        assertThat(view.districtName()).isEqualTo("Pune");
        assertThat(view.stateName()).isEqualTo("Maharashtra");
        assertThat(view.status()).isEqualTo("ACTIVE");
        assertThat(table).hasSize(1);
    }

    @Test
    void createLocksTheCustomerBeforeCheckingForADuplicate() {
        service.create(command(CUSTOMER, PUNE, "300"));

        InOrder order = inOrder(repository);
        order.verify(repository).lockCustomer(any(), any());
        order.verify(repository).lockByCustomerAndDistricts(COMPANY, CUSTOMER, KOLHAPUR, PUNE);
        order.verify(repository).saveAndFlush(any());
    }

    @Test
    void createRejectsZeroRate() {
        for (String rate : new String[]{"0", "-1", "0.00001", null}) {
            assertThatThrownBy(() -> service.create(command(CUSTOMER, PUNE, rate)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Rate per box must be greater than zero.");
        }
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsNegativeOdaAndOversizedValues() {
        assertThatThrownBy(() -> service.create(
                new SaveCommand(CUSTOMER, KOLHAPUR, PUNE, BigDecimal.TEN, true, new BigDecimal("-1"), null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.create(command(CUSTOMER, PUNE, "100000000")))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void createRejectsDuplicateDistrict() {
        service.create(command(CUSTOMER, PUNE, "300"));

        assertThatThrownBy(() -> service.create(command(CUSTOMER, PUNE, "350")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate from Kolhapur for this customer.");
        assertThat(table).hasSize(1);
    }

    @Test
    void createRejectsNonBusinessCustomer() {
        assertThatThrownBy(() -> service.create(command(INDIVIDUAL, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Asha is an individual customer");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsUnknownOrInactiveDistrict() {
        assertThatThrownBy(() -> service.create(command(CUSTOMER, UUID.randomUUID(), "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No such district");
        UUID closed = UUID.randomUUID();
        when(districtLookup.findDistrict(closed))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(closed, "OLD", "Old", false)));
        assertThatThrownBy(() -> service.create(command(CUSTOMER, closed, "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inactive");
    }

    @Test
    void listReturnsOnlyThatCustomer() {
        service.create(command(CUSTOMER, PUNE, "300"));
        service.create(command(CUSTOMER, GOA, "350"));
        service.create(command(OTHER_CUSTOMER, PUNE, "400"));

        assertThat(service.list(CUSTOMER, null)).extracting(View::districtName).containsExactly("North Goa", "Pune");
    }

    @Test
    void deleteSoftDeletes() {
        View row = service.create(command(CUSTOMER, PUNE, "300"));

        service.delete(row.id());

        assertThat(table).singleElement().satisfies(r -> assertThat(r.isDeleted()).isTrue());
        assertThat(service.list(CUSTOMER, null)).isEmpty();
        assertThatThrownBy(() -> service.delete(row.id())).isInstanceOf(ResourceNotFoundException.class);
        service.create(command(CUSTOMER, PUNE, "320")); // the district is free again
    }

    @Test
    void updateChangesTheRowAndRefusesAnotherRowsDistrict() {
        View pune = service.create(command(CUSTOMER, PUNE, "300"));
        service.create(command(CUSTOMER, GOA, "350"));

        View updated = service.update(pune.id(), new SaveCommand(CUSTOMER, KOLHAPUR, PUNE,
                new BigDecimal("310"), false, BigDecimal.ZERO, null));

        assertThat(updated.ratePerBox()).isEqualByComparingTo("310");
        assertThat(updated.odaApplicable()).isFalse();
        assertThatThrownBy(() -> service.update(pune.id(), command(CUSTOMER, GOA, "310")))
                .isInstanceOf(DuplicateResourceException.class);
        assertThatThrownBy(() -> service.update(pune.id(), command(OTHER_CUSTOMER, PUNE, "310")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.update(pune.id(),
                new SaveCommand(CUSTOMER, KOLHAPUR, PUNE, BigDecimal.TEN, null, null, 99L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void activateRefusesWhenAnotherLiveRowHasTheDistrict() {
        View row = service.create(command(CUSTOMER, PUNE, "300"));
        assertThat(service.deactivate(row.id()).status()).isEqualTo("INACTIVE");
        assertThat(service.activate(row.id()).status()).isEqualTo("ACTIVE");
        service.deactivate(row.id());
        // A stray second row, as if written behind the service's back.
        table.add(CustomerBoxRate.builder().customerId(CUSTOMER).fromDistrictId(KOLHAPUR).districtId(PUNE)
                .ratePerBox(BigDecimal.ONE).status(ZoneStatus.ACTIVE).build());

        assertThatThrownBy(() -> service.activate(row.id()))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate from Kolhapur for this customer.");
    }

    @Test
    void upsertCreatesThenUpdatesKeepingOdaWhenNotGiven() {
        assertThat(service.upsert(command(CUSTOMER, PUNE, "300"))).isEqualTo(UpsertOutcome.CREATED);
        CustomerBoxRate row = table.get(0);
        row.setOdaApplicable(false);
        row.setOdaCharge(new BigDecimal("99"));
        row.deactivate();

        assertThat(service.upsert(new SaveCommand(CUSTOMER, KOLHAPUR, PUNE, new BigDecimal("350"), null, null, 99L)))
                .isEqualTo(UpsertOutcome.UPDATED);

        assertThat(table).hasSize(1);
        assertThat(row.getRatePerBox()).isEqualByComparingTo("350");
        assertThat(row.isOdaApplicable()).isFalse();
        assertThat(row.getOdaCharge()).isEqualByComparingTo("99");
        assertThat(row.getStatus()).isEqualTo(ZoneStatus.INACTIVE);
    }

    // ------------------------------------------------------------------ From district

    @Test
    void createSavesFromDistrictAndShowsItsName() {
        View view = service.create(command(CUSTOMER, MUMBAI, PUNE, "300"));

        assertThat(view.fromDistrictId()).isEqualTo(MUMBAI);
        assertThat(view.fromDistrictName()).isEqualTo("Mumbai");
        assertThat(table).singleElement().satisfies(r -> assertThat(r.getFromDistrictId()).isEqualTo(MUMBAI));
    }

    @Test
    void sameToDistrictFromTwoFromDistrictsIsAllowed() {
        service.create(command(CUSTOMER, KOLHAPUR, PUNE, "300"));
        service.create(command(CUSTOMER, MUMBAI, PUNE, "200"));

        assertThat(table).extracting(CustomerBoxRate::getFromDistrictId).containsExactly(KOLHAPUR, MUMBAI);
        assertThat(service.upsert(command(CUSTOMER, MUMBAI, PUNE, "210"))).isEqualTo(UpsertOutcome.UPDATED);
        assertThat(table).extracting(CustomerBoxRate::getRatePerBox)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("300"), new BigDecimal("210"));
    }

    @Test
    void duplicateFromAndToRefused() {
        service.create(command(CUSTOMER, MUMBAI, PUNE, "300"));

        assertThatThrownBy(() -> service.create(command(CUSTOMER, MUMBAI, PUNE, "350")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate from Mumbai for this customer.");
        View kolhapur = service.create(command(CUSTOMER, KOLHAPUR, PUNE, "320"));
        assertThatThrownBy(() -> service.update(kolhapur.id(), command(CUSTOMER, MUMBAI, PUNE, "320")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate from Mumbai for this customer.");
        assertThat(table).hasSize(2);
    }

    @Test
    void createRequiresFromDistrict() {
        assertThatThrownBy(() -> service.create(command(CUSTOMER, null, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A From district is required.");
        assertThatThrownBy(() -> service.upsert(command(CUSTOMER, null, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A From district is required.");
        assertThatThrownBy(() -> service.create(command(CUSTOMER, UUID.randomUUID(), PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No such district");
        UUID closed = UUID.randomUUID();
        when(districtLookup.findDistrict(closed))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(closed, "OLD", "Old", false)));
        assertThatThrownBy(() -> service.create(command(CUSTOMER, closed, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("District OLD is inactive and cannot be used as a From district.");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void listFiltersByFromDistrict() {
        service.create(command(CUSTOMER, KOLHAPUR, PUNE, "300"));
        service.create(command(CUSTOMER, KOLHAPUR, GOA, "350"));
        service.create(command(CUSTOMER, MUMBAI, PUNE, "200"));
        service.create(command(OTHER_CUSTOMER, MUMBAI, GOA, "400"));

        assertThat(service.list(CUSTOMER, MUMBAI)).extracting(View::fromDistrictName, View::districtName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Mumbai", "Pune"));
        assertThat(service.list(CUSTOMER, KOLHAPUR)).extracting(View::districtName)
                .containsExactly("North Goa", "Pune");
        assertThat(service.list(CUSTOMER, null)).extracting(View::fromDistrictName, View::districtName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Kolhapur", "North Goa"),
                        org.assertj.core.groups.Tuple.tuple("Kolhapur", "Pune"),
                        org.assertj.core.groups.Tuple.tuple("Mumbai", "Pune"));
    }

    @Test
    void legacyRowWithoutFromIsListedButNotDuplicateOfNew() {
        CustomerBoxRate legacy = CustomerBoxRate.builder().customerId(CUSTOMER).districtId(PUNE)
                .ratePerBox(new BigDecimal("300")).status(ZoneStatus.ACTIVE).build();
        legacy.setId(UUID.randomUUID());
        table.add(legacy);

        View created = service.create(command(CUSTOMER, KOLHAPUR, PUNE, "320"));

        assertThat(created.fromDistrictId()).isEqualTo(KOLHAPUR);
        assertThat(service.list(CUSTOMER, null)).extracting(View::fromDistrictId, View::fromDistrictName)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(KOLHAPUR, "Kolhapur"),
                        org.assertj.core.groups.Tuple.tuple(null, null));
        assertThat(service.list(CUSTOMER, KOLHAPUR)).extracting(View::id).containsExactly(created.id());
        service.deactivate(legacy.getId());
        assertThat(service.activate(legacy.getId()).status()).isEqualTo("ACTIVE");
    }
}
