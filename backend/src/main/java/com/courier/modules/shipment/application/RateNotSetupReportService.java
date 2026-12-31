package com.courier.modules.shipment.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerRepository;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort.DistrictQuery;
import com.courier.modules.shipment.domain.RateNotSetupRow;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rate Not Setup report: TBB shipments booked without a customer rate that still wait for
 * one ({@code Shipment.rateNotSet}), oldest booking first, with how many days each has waited.
 *
 * <p>Scoped exactly like the MIS Report: the shipment search's own branch rule, a branch-bound
 * user pinned to shipments their branch booked, cancelled bookings left out, at most 366 days.
 * Branches, customers and districts are one batch lookup per page, never one per row.
 */
@Service
public class RateNotSetupReportService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<ShipmentStatus> NOT_CANCELLED = EnumSet.complementOf(EnumSet.of(ShipmentStatus.CANCELLED));
    private static final Sort ORDER = Sort.by(Sort.Order.asc("bookingDate"), Sort.Order.asc("shipmentNumber"));

    private final ShipmentService shipmentService;
    private final UserService userService;
    private final BranchRepository branchRepository;
    private final CustomerRepository customerRepository;
    private final PincodeCoverageLookupPort pincodeCoverage;
    private final Clock clock;

    @Autowired
    public RateNotSetupReportService(ShipmentService shipmentService, UserService userService,
                                     BranchRepository branchRepository, CustomerRepository customerRepository,
                                     PincodeCoverageLookupPort pincodeCoverage) {
        this(shipmentService, userService, branchRepository, customerRepository, pincodeCoverage, Clock.systemUTC());
    }

    RateNotSetupReportService(ShipmentService shipmentService, UserService userService,
                              BranchRepository branchRepository, CustomerRepository customerRepository,
                              PincodeCoverageLookupPort pincodeCoverage, Clock clock) {
        this.shipmentService = shipmentService;
        this.userService = userService;
        this.branchRepository = branchRepository;
        this.customerRepository = customerRepository;
        this.pincodeCoverage = pincodeCoverage;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('REPORT_READ') or hasAuthority('SHIPMENT_READ') or @ticks.can('rate-not-setup-report', 'READ')")
    public Page<RateNotSetupRow> search(LocalDate bookedFrom, LocalDate bookedTo, UUID businessCustomerId,
                                        UUID branchId, Pageable pageable) {
        MisReportService.validate(bookedFrom, bookedTo);
        CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        boolean unrestricted = caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN);
        UUID ownBranch = unrestricted ? null : userService.getCurrent().getBranchId();
        UUID bookingBranch = !unrestricted && ownBranch != null ? ownBranch : branchId;

        ShipmentCriteria criteria = new ShipmentCriteria(NOT_CANCELLED, bookingBranch, null, null, null, null,
                bookedFrom, bookedTo, null, null, null, null, null, null, null, null, businessCustomerId)
                .withRateNotSet();
        Page<Shipment> page = shipmentService.search(criteria,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), ORDER));
        List<Shipment> shipments = page.getContent();
        if (shipments.isEmpty()) {
            return page.map(s -> null);
        }

        Set<UUID> branchIds = shipments.stream().map(Shipment::getBookingBranchId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, Branch> branches = branchIds.isEmpty() ? Map.of()
                : branchRepository.findAllByIdIn(branchIds).stream()
                        .collect(Collectors.toMap(Branch::getId, Function.identity(), (a, b) -> a));

        Set<UUID> customerIds = shipments.stream().map(Shipment::getBusinessCustomerId)
                .filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
        Map<UUID, Customer> customers = customerIds.isEmpty() ? Map.of()
                : customerRepository.findAllById(customerIds).stream()
                        .collect(Collectors.toMap(Customer::getId, Function.identity(), (a, b) -> a));

        Set<DistrictQuery> queries = new LinkedHashSet<>();
        for (Shipment s : shipments) {
            if (hasText(s.getPickupPincode())) {
                queries.add(new DistrictQuery(s.getPickupPincode(), null));
            }
            if (hasText(s.getDeliveryPincode())) {
                queries.add(new DistrictQuery(s.getDeliveryPincode(), s.getDestinationAreaId()));
            }
        }
        Map<String, String> districts = queries.isEmpty() ? Map.of() : pincodeCoverage.districtNames(queries);

        LocalDate today = LocalDate.now(clock.withZone(IST));
        return page.map(s -> {
            Branch booking = s.getBookingBranchId() == null ? null : branches.get(s.getBookingBranchId());
            String branchName = booking == null ? null : booking.getBranchName();
            Customer customer = s.getBusinessCustomerId() == null ? null : customers.get(s.getBusinessCustomerId());
            String customerName = customer != null && hasText(customer.displayName())
                    ? customer.displayName() : s.getSenderName();
            LocalDate since = s.getRateNotSetSince() != null
                    ? s.getRateNotSetSince().atZone(IST).toLocalDate() : s.getBookingDate();
            return new RateNotSetupRow(
                    s.getId(), s.getBookingDate(), s.getShipmentNumber(), customerName, branchName,
                    district(districts, s.getPickupPincode(), null),
                    district(districts, s.getDeliveryPincode(), s.getDestinationAreaId()),
                    s.getDeliveryPincode(), s.getNumberOfPackages(), s.getChargeableWeight(), branchName,
                    s.getRateNotSetSince(),
                    since == null ? null : Math.max(0L, ChronoUnit.DAYS.between(since, today)));
        });
    }

    private static String district(Map<String, String> districts, String pincode, UUID areaId) {
        return hasText(pincode) ? districts.get(PincodeCoverageLookupPort.districtKey(pincode, areaId)) : null;
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
