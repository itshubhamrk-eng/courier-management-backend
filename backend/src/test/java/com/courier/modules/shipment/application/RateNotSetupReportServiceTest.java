package com.courier.modules.shipment.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.customer.domain.CustomerType;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.shipment.domain.RateNotSetupRow;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentSpecifications;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateNotSetupReportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 31);
    /** 31 Dec 2026, 00:30 in India — still 30 Dec in UTC: today is the India day. */
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-30T19:00:00Z"), ZoneOffset.UTC);

    private final ShipmentService shipments = mock(ShipmentService.class);
    private final UserService users = mock(UserService.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final PincodeCoverageLookupPort coverage = mock(PincodeCoverageLookupPort.class);
    private final RateNotSetupReportService service =
            new RateNotSetupReportService(shipments, users, branches, customers, coverage, NOW);

    private final Branch pune = Branch.builder().branchCode("PUN").branchName("Pune Branch").city("PUNE").build();
    private final Branch hub = Branch.builder().branchCode("HUB").branchName("Rajkot Hub").city("RAJKOT").build();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(users.getCurrent()).thenReturn(User.builder().branchId(pune.getId()).build());
        when(branches.findAllByIdIn(anyCollection())).thenReturn(List.of(pune, hub));
        when(customers.findAllById(anyCollection())).thenReturn(List.of());
        when(coverage.districtNames(anyCollection())).thenReturn(Map.of());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        CompanyContext.clear();
    }

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private Shipment waiting() {
        Shipment s = Shipment.builder()
                .shipmentNumber("1055068").bookingDate(LocalDate.of(2026, 12, 10))
                .bookingBranchId(pune.getId()).senderName("WALK-IN SENDER")
                .pickupPincode("411001").deliveryPincode("360001")
                .numberOfPackages(3).chargeableWeight(new BigDecimal("25"))
                .status(ShipmentStatus.BOOKED)
                .build();
        s.setRateNotSet(true);
        return s;
    }

    private void found(Shipment... rows) {
        when(shipments.search(any(), any())).thenAnswer(inv ->
                new PageImpl<>(List.of(rows), inv.getArgument(1, Pageable.class), rows.length));
    }

    @Test
    @DisplayName("fills every column: TBB customer name, booking branch, both districts, days pending from the flag date")
    void mapsEveryColumn() {
        signedIn(Roles.COMPANY_ADMIN);
        Customer tbb = Customer.builder().customerType(CustomerType.BUSINESS).companyName("WELMADE").build();
        Shipment s = waiting();
        s.setBusinessCustomerId(tbb.getId());
        // 20 Dec 2026, 02:00 in India (19 Dec in UTC): 11 India days to 31 Dec.
        s.setRateNotSetSince(Instant.parse("2026-12-19T20:30:00Z"));
        found(s);
        when(customers.findAllById(anyCollection())).thenReturn(List.of(tbb));
        when(coverage.districtNames(anyCollection())).thenReturn(Map.of(
                PincodeCoverageLookupPort.districtKey("411001", null), "PUNE",
                PincodeCoverageLookupPort.districtKey("360001", null), "RAJKOT"));

        RateNotSetupRow row = service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0);

        assertThat(row.shipmentId()).isEqualTo(s.getId());
        assertThat(row.bookingDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(row.awbNo()).isEqualTo("1055068");
        assertThat(row.customerName()).isEqualTo("WELMADE");
        assertThat(row.fromBranch()).isEqualTo("Pune Branch");
        assertThat(row.bookingBranchName()).isEqualTo("Pune Branch");
        assertThat(row.fromDistrict()).isEqualTo("PUNE");
        assertThat(row.toDistrict()).isEqualTo("RAJKOT");
        assertThat(row.toPincode()).isEqualTo("360001");
        assertThat(row.pieces()).isEqualTo(3);
        assertThat(row.chargeableWeight()).isEqualByComparingTo("25");
        assertThat(row.rateNotSetSince()).isEqualTo(Instant.parse("2026-12-19T20:30:00Z"));
        assertThat(row.daysPending()).isEqualTo(11L);
        // Every lookup is one batch per page.
        verify(customers, times(1)).findAllById(anyCollection());
        verify(coverage, times(1)).districtNames(anyCollection());
        verify(branches, times(1)).findAllByIdIn(anyCollection());
    }

    @Test
    @DisplayName("no TBB customer: the sender's name; no flag date: days pending count from the booking date")
    void fallbacks() {
        signedIn(Roles.COMPANY_ADMIN);
        found(waiting());

        RateNotSetupRow row = service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0);

        assertThat(row.customerName()).isEqualTo("WALK-IN SENDER");
        assertThat(row.rateNotSetSince()).isNull();
        assertThat(row.daysPending()).isEqualTo(21L);
        assertThat(row.fromDistrict()).isNull();
    }

    @Test
    @DisplayName("asks only for flagged shipments, cancelled left out, oldest booking first")
    void onlyFlagged() {
        signedIn(Roles.COMPANY_ADMIN);
        found();
        UUID customer = UUID.randomUUID();

        service.search(FROM, TO, customer, null, PageRequest.of(0, 20));

        ArgumentCaptor<ShipmentCriteria> criteria = ArgumentCaptor.forClass(ShipmentCriteria.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(shipments).search(criteria.capture(), pageable.capture());
        assertThat(criteria.getValue().rateNotSet()).isTrue();
        assertThat(criteria.getValue().statuses()).doesNotContain(ShipmentStatus.CANCELLED).contains(ShipmentStatus.BOOKED);
        assertThat(criteria.getValue().bookingDateFrom()).isEqualTo(FROM);
        assertThat(criteria.getValue().bookingDateTo()).isEqualTo(TO);
        assertThat(criteria.getValue().parentCustomerId()).isEqualTo(customer);
        assertThat(pageable.getValue().getSort().getOrderFor("bookingDate")).isNotNull()
                .extracting(Sort.Order::getDirection).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    @DisplayName("the rateNotSet criterion is kept by the criteria helpers and none() leaves it off")
    void criterionShape() {
        assertThat(ShipmentCriteria.none().rateNotSet()).isNull();
        ShipmentCriteria flagged = ShipmentCriteria.none().withRateNotSet();
        assertThat(flagged.rateNotSet()).isTrue();
        assertThat(flagged.withoutLegacy().rateNotSet()).isTrue();
        assertThat(flagged.withParentCustomer(UUID.randomUUID()).rateNotSet()).isTrue();
        assertThat(ShipmentSpecifications.matching(flagged)).isNotNull();
    }

    @Test
    @DisplayName("a branch user is pinned to their own booking branch; an admin may pick any or none")
    void scope() {
        signedIn(Roles.BRANCH_MANAGER);
        found();
        service.search(FROM, TO, null, hub.getId(), PageRequest.of(0, 20));
        signedIn(Roles.COMPANY_ADMIN);
        service.search(FROM, TO, null, hub.getId(), PageRequest.of(0, 20));
        service.search(FROM, TO, null, null, PageRequest.of(0, 20));

        ArgumentCaptor<ShipmentCriteria> criteria = ArgumentCaptor.forClass(ShipmentCriteria.class);
        verify(shipments, times(3)).search(criteria.capture(), any());
        assertThat(criteria.getAllValues().get(0).bookingBranchId()).isEqualTo(pune.getId());
        assertThat(criteria.getAllValues().get(1).bookingBranchId()).isEqualTo(hub.getId());
        assertThat(criteria.getAllValues().get(2).bookingBranchId()).isNull();
    }

    @Test
    @DisplayName("both booking dates are required, in order, and at most 366 days apart")
    void dateRangeRules() {
        signedIn(Roles.COMPANY_ADMIN);
        Pageable p = PageRequest.of(0, 20);
        assertThatThrownBy(() -> service.search(null, TO, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(FROM, null, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(TO, FROM, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(FROM, FROM.plusDays(366), null, null, p)).isInstanceOf(BusinessRuleException.class);
        found();
        service.search(FROM, FROM.plusDays(365), null, null, p);
    }
}
