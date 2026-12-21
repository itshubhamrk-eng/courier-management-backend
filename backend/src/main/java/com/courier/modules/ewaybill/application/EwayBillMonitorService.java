package com.courier.modules.ewaybill.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillMonitorRow;
import com.courier.modules.ewaybill.domain.EwayBillMonitorView;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * E-Way Bills that need attention. A branch-bound user sees only bills of shipments booked at
 * or delivered by their own branch; a company admin sees all and may filter by any branch.
 */
@Service
@RequiredArgsConstructor
public class EwayBillMonitorService {

    private static final String MAY_READ =
            "hasAuthority('EWAY_BILL_READ') or @ticks.can('eway-bill-monitor', 'READ')";
    private static final Duration SOON = Duration.ofHours(24);
    /** Part-A lapses after 15 days without a vehicle; shown from here on, in time to act. */
    private static final Duration OLD_PART_A = Duration.ofDays(12);

    private final EwayBillRepository repository;
    private final CompanyEwayBillConfigRepository configRepository;
    private final UserService userService;

    /** @param accountBlockedReason why the GSP refused the company's login, null when it did not */
    public record Counts(Map<EwayBillMonitorView, Long> counts, String accountBlockedReason) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(MAY_READ)
    public Page<EwayBillMonitorRow> search(String view, UUID branchId, int page, int size) {
        EwayBillMonitorView chosen = parse(view);
        Instant now = Instant.now();
        return repository.monitor(requireCompany(), chosen.name(), ownBranchOr(branchId), now.plus(SOON),
                now.minus(OLD_PART_A), PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 5000),
                        order(chosen)));
    }

    @Transactional(readOnly = true)
    @PreAuthorize(MAY_READ)
    public Counts counts(UUID branchId) {
        UUID companyId = requireCompany();
        UUID branch = ownBranchOr(branchId);
        Instant now = Instant.now();
        Map<EwayBillMonitorView, Long> counts = new EnumMap<>(EwayBillMonitorView.class);
        for (EwayBillMonitorView view : EwayBillMonitorView.values()) {
            counts.put(view, repository.monitorCount(companyId, view.name(), branch, now.plus(SOON),
                    now.minus(OLD_PART_A)));
        }
        String blocked = configRepository.findAllWithinCompany(companyId).stream()
                .filter(c -> c.isEnabled() && c.isBlocked())
                .map(CompanyEwayBillConfig::getBlockedReason)
                .map(reason -> reason == null ? "The GSP refused the login." : reason)
                .findFirst().orElse(null);
        return new Counts(counts, blocked);
    }

    private static Sort order(EwayBillMonitorView view) {
        return switch (view) {
            case EXPIRING -> Sort.by("validUntil", "id");
            case WAITING_RETRY -> Sort.by("nextRetryAt", "id");
            default -> Sort.by(Sort.Direction.DESC, "createdAt", "id");
        };
    }

    private static EwayBillMonitorView parse(String view) {
        if (view == null || view.isBlank()) {
            return EwayBillMonitorView.ALL;
        }
        try {
            return EwayBillMonitorView.valueOf(view.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessRuleException("No such E-Way Bill list: " + view);
        }
    }

    /** Own branch for a branch-bound user; otherwise the requested branch (null = all). */
    private UUID ownBranchOr(UUID requested) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            return requested;
        }
        UUID own = userService.getCurrent().getBranchId();
        return own != null ? own : requested;
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
    }
}
