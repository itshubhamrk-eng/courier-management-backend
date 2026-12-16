package com.courier.modules.shipment.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.shipment.domain.ShipmentShortageRepository;
import com.courier.modules.shipment.domain.ShortageReportRow;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Short Shipment Report: shipments left short at an In Scan, with whether they were received later.
 * A branch-bound user sees only shortages touching their own branch (receiving, sending or booking);
 * a company admin sees all and may filter by any branch.
 */
@Service
@RequiredArgsConstructor
public class ShipmentShortageReportService {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<String> STATUSES = Set.of("ALL", "OPEN", "RECEIVED");

    private final ShipmentShortageRepository repository;
    private final UserService userService;

    record Range(Instant from, Instant to) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public Page<ShortageReportRow> search(LocalDate from, LocalDate to, String status, UUID branchId, Pageable pageable) {
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        String s = status == null ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(s)) {
            throw new BusinessRuleException("Status must be ALL, OPEN or RECEIVED.");
        }
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        boolean unrestricted = caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN);
        UUID ownBranch = unrestricted ? null : userService.getCurrent().getBranchId();
        Range range = range(from, to);
        return repository.report(companyId, range.from(), range.to(), s,
                effectiveBranch(unrestricted, ownBranch, branchId), pageable);
    }

    /** Own branch for a branch-bound user; otherwise the requested branch (null = all). */
    static UUID effectiveBranch(boolean unrestricted, UUID ownBranch, UUID requested) {
        return !unrestricted && ownBranch != null ? ownBranch : requested;
    }

    /** Whole India days [from 00:00, to+1 00:00); a missing end is open. */
    static Range range(LocalDate from, LocalDate to) {
        Instant start = from == null ? Instant.EPOCH : from.atStartOfDay(IST).toInstant();
        Instant end = to == null ? Instant.parse("9999-01-01T00:00:00Z") : to.plusDays(1).atStartOfDay(IST).toInstant();
        return new Range(start, end);
    }
}
