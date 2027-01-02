package com.courier.modules.shipment.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.shipment.domain.MisReportRow;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MIS Report: one line per shipment booked in a date range, in the owner's Excel layout
 * (booking, both parties, origin and destination, last manifest, weights, invoice, TAT,
 * delivery date, EDD, status and POD).
 *
 * <p>Scoped exactly like the Booking Report: the shipment search's own branch rule, and a
 * branch-bound user is pinned to shipments their branch booked. Cancelled bookings are left out.
 * Every lookup a row needs (branches, manifests, delivery dates, POD) is one batch query per
 * page, never one per row.
 */
@Service
@RequiredArgsConstructor
public class MisReportService {

    static final int MAX_DAYS = 366;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Set<ShipmentStatus> NOT_CANCELLED = EnumSet.complementOf(EnumSet.of(ShipmentStatus.CANCELLED));
    private static final Sort ORDER = Sort.by(Sort.Order.asc("bookingDate"), Sort.Order.asc("shipmentNumber"));

    private final ShipmentService shipmentService;
    private final UserService userService;
    private final ShipmentStatusHistoryRepository historyRepository;
    private final ManifestRepository manifestRepository;
    private final BranchRepository branchRepository;
    private final ShipmentDocumentRepository documentRepository;

    @Transactional(readOnly = true)
    @PreAuthorize("hasAuthority('REPORT_READ') or hasAuthority('SHIPMENT_READ') or @ticks.can('mis-report', 'READ')")
    public Page<MisReportRow> search(LocalDate bookedFrom, LocalDate bookedTo, UUID businessCustomerId,
                                     UUID branchId, Pageable pageable) {
        validate(bookedFrom, bookedTo);
        UUID companyId = CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request."));
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        boolean unrestricted = caller.isPlatformTier() || caller.hasRole(Roles.COMPANY_ADMIN);
        UUID ownBranch = unrestricted ? null : userService.getCurrent().getBranchId();
        UUID bookingBranch = !unrestricted && ownBranch != null ? ownBranch : branchId;

        ShipmentCriteria criteria = new ShipmentCriteria(NOT_CANCELLED, bookingBranch, null, null, null, null,
                bookedFrom, bookedTo, null, null, null, null, null, null, null, null, businessCustomerId);
        Page<Shipment> page = shipmentService.search(criteria,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), ORDER));
        List<Shipment> shipments = page.getContent();
        if (shipments.isEmpty()) {
            return page.map(s -> null);
        }
        List<UUID> ids = shipments.stream().map(Shipment::getId).toList();

        List<ShipmentStatusHistory> steps = historyRepository.findManifestStepsForShipments(ids, companyId);
        Set<UUID> manifestIds = steps.stream().map(ShipmentStatusHistory::getManifestId).collect(Collectors.toSet());
        Map<UUID, Manifest> manifests = manifestIds.isEmpty() ? Map.of()
                : manifestRepository.findAllByCompanyIdAndIdIn(companyId, manifestIds).stream()
                        // A cancelled manifest took the shipment nowhere: the one before it counts.
                        .filter(m -> !m.isCancelled())
                        .collect(Collectors.toMap(Manifest::getId, Function.identity(), (a, b) -> a));
        Map<UUID, UUID> lastManifest = lastManifestOf(steps, manifests.keySet());

        Set<UUID> branchIds = new HashSet<>();
        shipments.forEach(s -> { branchIds.add(s.getBookingBranchId()); branchIds.add(s.getDeliveryBranchId()); });
        manifests.values().forEach(m -> branchIds.add(m.getDeliveryBranchId()));
        branchIds.remove(null);
        Map<UUID, Branch> branches = branchIds.isEmpty() ? Map.of()
                : branchRepository.findAllByIdIn(branchIds).stream()
                        .collect(Collectors.toMap(Branch::getId, Function.identity(), (a, b) -> a));

        Map<UUID, Instant> deliveredAt = shipmentService.deliveredAtFor(ids);
        Map<UUID, MisReportRow.PodSource> pod = podOf(ids, companyId);

        return page.map(s -> {
            UUID manifestId = lastManifest.get(s.getId());
            Manifest manifest = manifestId == null ? null : manifests.get(manifestId);
            LocalDate delivered = deliveredAt.get(s.getId()) == null ? null
                    : deliveredAt.get(s.getId()).atZone(IST).toLocalDate();
            return new MisReportRow(
                    s.getId(), s.getBookingDate(), s.getShipmentNumber(),
                    s.getSenderName(), cityOrName(branchOf(branches, s.getBookingBranchId())),
                    s.getReceiverName(), firstNonBlank(s.getToCity(), city(branchOf(branches, s.getDeliveryBranchId()))),
                    manifestLocation(manifest, branches),
                    s.getNumberOfPackages(), s.getActualWeight(), s.getChargeableWeight(),
                    s.getInvoiceNumber(), s.getInvoiceValue() != null ? s.getInvoiceValue() : s.getDeclaredValue(),
                    delivered == null || s.getBookingDate() == null ? null
                            : ChronoUnit.DAYS.between(s.getBookingDate(), delivered),
                    delivered, s.getExpectedDeliveryDate(), s.getStatus(), pod.get(s.getId()));
        });
    }

    static void validate(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new BusinessRuleException("Choose both booking dates, from and to.");
        }
        if (to.isBefore(from)) {
            throw new BusinessRuleException("The 'to' date cannot be before the 'from' date.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new BusinessRuleException("Choose at most " + MAX_DAYS + " days of bookings.");
        }
    }

    /** Shipment id -> the manifest of its newest history entry that names one not cancelled. */
    private Map<UUID, UUID> lastManifestOf(Collection<ShipmentStatusHistory> steps, Set<UUID> live) {
        Map<UUID, UUID> out = new HashMap<>();
        // Newest first from the repository; keep the first seen per shipment, and re-check the
        // time in case two entries tie or arrive out of order.
        Map<UUID, Instant> at = new HashMap<>();
        for (ShipmentStatusHistory h : steps) {
            if (!live.contains(h.getManifestId())) continue;
            Instant seen = at.get(h.getShipmentId());
            if (seen == null || (h.getChangedAt() != null && h.getChangedAt().isAfter(seen))) {
                out.put(h.getShipmentId(), h.getManifestId());
                at.put(h.getShipmentId(), h.getChangedAt() == null ? Instant.EPOCH : h.getChangedAt());
            }
        }
        return out;
    }

    /** A delivery photo/signature wins over an uploaded POD document. */
    private Map<UUID, MisReportRow.PodSource> podOf(List<UUID> ids, UUID companyId) {
        Map<UUID, MisReportRow.PodSource> out = new HashMap<>();
        shipmentService.podAssetsFor(ids).forEach((id, assets) -> {
            if (assets != null && assets.stream().map(ShipmentAsset::getAssetUrl).anyMatch(Objects::nonNull)) {
                out.put(id, MisReportRow.PodSource.PHOTO);
            }
        });
        List<UUID> rest = ids.stream().filter(id -> !out.containsKey(id)).toList();
        if (!rest.isEmpty()) {
            List<ShipmentDocument> docs = documentRepository.findByShipmentIdInAndDocumentTypeWithinCompany(
                    rest, ShipmentDocumentType.POD, companyId);
            (docs == null ? List.<ShipmentDocument>of() : docs)
                    .forEach(d -> out.putIfAbsent(d.getShipmentId(), MisReportRow.PodSource.DOCUMENT));
        }
        return out;
    }

    private static String manifestLocation(Manifest m, Map<UUID, Branch> branches) {
        if (m == null) {
            return null;
        }
        Branch to = branchOf(branches, m.getDeliveryBranchId());
        return firstNonBlank(to == null ? null : to.getBranchName(), city(to), m.getDestinationCity());
    }

    private static Branch branchOf(Map<UUID, Branch> branches, UUID id) {
        return id == null ? null : branches.get(id);
    }

    private static String cityOrName(Branch b) {
        return b == null ? null : firstNonBlank(b.getCity(), b.getBranchName());
    }

    private static String city(Branch b) {
        return b == null ? null : b.getCity();
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }
}
