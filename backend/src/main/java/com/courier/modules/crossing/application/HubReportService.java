package com.courier.modules.crossing.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.crossing.domain.HubReceivedQueries;
import com.courier.modules.crossing.domain.HubReceivedQueries.DispatchLeg;
import com.courier.modules.crossing.domain.HubReceivedQueries.Filter;
import com.courier.modules.crossing.domain.HubReceivedQueries.ManifestRef;
import com.courier.modules.crossing.domain.HubReceivedQueries.ReceivedScan;
import com.courier.modules.crossing.domain.HubReceivedQueries.Totals;
import com.courier.shared.activity.application.ActivityActorResolver;
import com.courier.shared.activity.application.ActivityActorResolver.ActivityActor;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Hub Reports' "Shipments Received at Hub". The other two tabs (booked at the hub, manifests
 * created at the hub) reuse {@code GET /shipments} and {@code GET /manifests}.
 *
 * <p>Scope: a COMPANY_ADMIN (or platform user) picks any hub; every other login only ever
 * sees its own branch, whatever hub id it sends — the same "branch-bound caller is limited to
 * its own branch" rule {@code ShipmentServiceImpl.ownBranchScope} applies.
 */
@Service
@RequiredArgsConstructor
public class HubReportService {

    /** Report days are India business days, as in {@code BookingSummaryServiceImpl}. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final HubReceivedQueries queries;
    private final UserService userService;
    private final ActivityActorResolver actorResolver;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('HUB_READ')")
    public Page<HubReceivedRow> received(UUID hubBranchId, LocalDate from, LocalDate to, String search,
                                         Pageable pageable) {
        Page<ReceivedScan> page = queries.received(filter(hubBranchId, from, to, search), pageable);
        List<ReceivedScan> scans = page.getContent();
        if (scans.isEmpty()) {
            return page.map(s -> null);
        }
        UUID companyId = requireCompany();

        Map<UUID, List<DispatchLeg>> legs = queries
                .dispatchLegs(companyId, scans.stream().map(ReceivedScan::shipmentId).collect(Collectors.toSet()))
                .stream().collect(Collectors.groupingBy(DispatchLeg::shipmentId));
        Map<ReceivedScan, DispatchLeg> legOf = new HashMap<>();
        Set<UUID> manifestIds = new HashSet<>();
        for (ReceivedScan s : scans) {
            DispatchLeg leg = legs.getOrDefault(s.shipmentId(), List.of()).stream()
                    .filter(l -> l.dispatchedAt() != null && !l.dispatchedAt().isAfter(s.receivedAt()))
                    .max(Comparator.comparing(DispatchLeg::dispatchedAt))
                    .orElse(null);
            if (leg != null) {
                legOf.put(s, leg);
            }
            UUID manifestId = s.manifestId() != null ? s.manifestId() : leg == null ? null : leg.manifestId();
            if (manifestId != null) {
                manifestIds.add(manifestId);
            }
        }
        Map<UUID, ManifestRef> manifests = manifestIds.isEmpty() ? Map.of()
                : queries.manifests(companyId, manifestIds).stream()
                        .collect(Collectors.toMap(ManifestRef::id, m -> m, (a, b) -> a));
        Map<UUID, ActivityActor> people = actorResolver.resolve(
                scans.stream().map(ReceivedScan::receivedBy).filter(Objects::nonNull).collect(Collectors.toSet()));

        return page.map(s -> {
            DispatchLeg leg = legOf.get(s);
            UUID manifestId = s.manifestId() != null ? s.manifestId() : leg == null ? null : leg.manifestId();
            ManifestRef manifest = manifestId == null ? null : manifests.get(manifestId);
            UUID fromBranch = leg != null && leg.fromBranchId() != null ? leg.fromBranchId()
                    : manifest == null ? null : manifest.bookingBranchId();
            ActivityActor actor = s.receivedBy() == null ? null : people.get(s.receivedBy());
            return new HubReceivedRow(s.receivedAt(), s.shipmentId(), s.shipmentNumber(), s.trackingNumber(),
                    manifestId, manifest == null ? null : manifest.manifestNumber(), fromBranch,
                    s.toCity(), s.deliveryBranchId(), s.boxes(), s.weight(),
                    s.receivedBy(), actor == null ? null : actor.fullName());
        });
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('HUB_READ')")
    public HubReceivedTotals receivedTotals(UUID hubBranchId, LocalDate from, LocalDate to, String search) {
        Totals t = queries.totals(filter(hubBranchId, from, to, search));
        return new HubReceivedTotals(t.count(), t.boxes(), t.weight());
    }

    private Filter filter(UUID requestedHub, LocalDate from, LocalDate to, String search) {
        UUID hub = scopedHub(requestedHub);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate start = from == null ? today : from;
        LocalDate end = to == null ? today : to;
        if (end.isBefore(start)) {
            throw new BusinessRuleException("The 'to' date cannot be before the 'from' date.");
        }
        String term = search == null || search.isBlank() ? null : search.trim();
        return new Filter(requireCompany(), hub,
                start.atStartOfDay(BUSINESS_ZONE).toInstant(),
                end.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant(), term);
    }

    /** An admin's pick, or the caller's own branch (a hub login's branch is its hub). */
    private UUID scopedHub(UUID requested) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN)) {
            if (requested == null) {
                throw new BusinessRuleException("Pick a hub.");
            }
            return requested;
        }
        User me = userService.getCurrent();
        UUID own = me.getBranchId() != null ? me.getBranchId() : me.getHubId();
        if (own == null) {
            throw new BusinessRuleException("No hub is assigned to your login — ask an admin.");
        }
        return own;
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Hub Reports belong to a company."));
    }
}
