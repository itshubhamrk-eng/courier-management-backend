package com.courier.modules.shipment.application;

import com.courier.modules.shipment.api.dto.ShipmentActivityEntryResponse;
import com.courier.modules.shipment.api.dto.ShipmentActivityEntryResponse.Change;
import com.courier.modules.shipment.domain.BranchLookupPort;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.shared.activity.application.ActivityActorResolver;
import com.courier.shared.activity.application.EntityActivityRecorder;
import com.courier.shared.activity.domain.ActivityLog;
import com.courier.shared.activity.domain.ActivityLogRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A shipment's full History for staff: every action recorded against it (booking, each status
 * step, edits with old → new values, weight / rate and payment-mode changes, documents, photos,
 * POD, commission, views), who did it, their branch or hub, and when. Newest first.
 *
 * <p>Built from the record-level activity rows ({@link EntityActivityRecorder}), plus any status
 * step in {@code shipment_status_history} that has no activity row of its own — shipments booked
 * before that recorder existed still show their status steps and who moved them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShipmentActivityService {

    /** A status-history row and its activity row are the same step when this close together. */
    private static final Duration SAME_STEP = Duration.ofSeconds(30);

    /** Values a status row carries that are ids for the system, not anything to show. */
    private static final Set<String> STATUS_INTERNAL_KEYS = Set.of("branchId", "manifestId", "vehicleId", "remarks");

    private static final Set<String> VIEW_ACTIONS = Set.of("SHIPMENT_VIEWED", "SHIPMENT_TRACKED");

    private static final Map<String, String> TITLES = Map.ofEntries(
            Map.entry("SHIPMENT_EDITED", "Shipment edited"),
            Map.entry("SHIPMENT_WEIGHT_RATE_CHANGED", "Weight / rate changed"),
            Map.entry("SHIPMENT_PAYMENT_MODE_CHANGED", "Payment mode changed"),
            Map.entry("SHIPMENT_DOCUMENT_ADDED", "Document added"),
            Map.entry("SHIPMENT_PHOTO_UPLOADED", "Photo uploaded"),
            Map.entry("SHIPMENT_POD_UPLOADED", "POD uploaded"),
            Map.entry("SHIPMENT_POD_ATTACHED", "POD attached"),
            Map.entry("SHIPMENT_POD_APPROVED", "POD approved"),
            Map.entry("SHIPMENT_COMMISSION_CREDITED", "Commission credited"),
            Map.entry("SHIPMENT_VIEWED", "Viewed"),
            Map.entry("SHIPMENT_TRACKED", "Tracked"),
            Map.entry("STATUS_MANUAL_OVERRIDE", "Status changed manually"));

    private final ShipmentService shipmentService;
    private final ActivityLogRepository activityRepository;
    private final ActivityActorResolver actorResolver;
    private final BranchLookupPort branchLookup;
    private final ObjectMapper objectMapper;

    /** Optional so hand-built tests keep working; absent means nothing is hidden. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;

    /**
     * Edit fields that are money. A TBB shipment's are left out of its History for anyone
     * but Company Admin (owner's rule 2026-12-31). Weights, declared and invoice values stay.
     */
    private static final Set<String> MONEY_FIELDS = Set.of("freight", "ratePerKg", "otherCharges", "odaCharge",
            "gstAmount", "netAmount", "commission", "fuelCharge", "handlingCharge", "insuranceCharge",
            "applicableCharges", "discountAmount", "roundOff", "toPayCharge", "doorDeliveryCharge",
            "appointmentDeliveryCharge", "dodCodCharge", "totalCommission", "walletAmount");

    @Transactional(readOnly = true)
    public List<ShipmentActivityEntryResponse> history(UUID shipmentId) {
        // Reader permission, company scope and "not found" all come from getById.
        Shipment shipment = shipmentService.getById(shipmentId);
        UUID companyId = shipment.getCompanyId();

        List<ActivityLog> rows = activityRepository.findByCompanyIdAndModuleAndEntityTypeAndEntityIdOrderByOccurredAtAsc(
                companyId, EntityActivityRecorder.SHIPMENT, EntityActivityRecorder.SHIPMENT, shipmentId.toString());
        List<ShipmentStatusHistory> steps = shipmentService.getHistory(shipmentId);

        // Older rows have no stamped name / branch: look the people up once.
        Set<UUID> people = new LinkedHashSet<>();
        rows.stream().filter(r -> r.getActorName() == null).map(ActivityLog::getUserId).forEach(people::add);
        steps.forEach(s -> people.add(s.getChangedBy()));
        people.remove(null);
        Map<UUID, ActivityActorResolver.ActivityActor> actors = people.isEmpty() ? Map.of() : actorResolver.resolve(people);
        Map<UUID, String> places = new HashMap<>();

        List<ShipmentActivityEntryResponse> out = new ArrayList<>();
        for (ActivityLog r : rows) {
            out.add(fromActivity(r, actors, places, companyId));
        }
        for (ShipmentStatusHistory s : steps) {
            if (!hasActivityFor(rows, s)) {
                out.add(fromStatusHistory(s, actors, places, companyId));
            }
        }
        if (tbbVisibility != null && tbbVisibility.hides(shipment.getPaymentModeId())) {
            out.replaceAll(ShipmentActivityService::withoutMoney);
        }
        out.sort(Comparator.comparing(ShipmentActivityEntryResponse::occurredAt,
                Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
        return out;
    }

    private ShipmentActivityEntryResponse fromActivity(ActivityLog r, Map<UUID, ActivityActorResolver.ActivityActor> actors,
                                                       Map<UUID, String> places, UUID companyId) {
        Map<String, Object> oldV = parse(r.getOldValue());
        Map<String, Object> newV = parse(r.getNewValue());
        String action = r.getAction();
        ActivityActorResolver.ActivityActor actor = r.getActorName() != null
                ? new ActivityActorResolver.ActivityActor(r.getActorName(), r.getActorBranch())
                : actors.get(r.getUserId());
        String userName = actor != null && actor.fullName() != null && !actor.fullName().isBlank()
                ? actor.fullName() : r.getUsername();

        String kind;
        String title;
        String location = null;
        String remarks = null;
        List<Change> changes;
        if (action != null && action.startsWith("STATUS_") && !"STATUS_MANUAL_OVERRIDE".equals(action)) {
            String status = action.substring("STATUS_".length());
            kind = "BOOKED".equals(status) ? "BOOKED" : "STATUS";
            title = "BOOKED".equals(status) ? "Booked" : "Status: " + label(status);
            location = placeName(asUuid(newV.get("branchId")), places, companyId);
            remarks = Objects.toString(newV.get("remarks"), null);
            changes = "BOOKED".equals(status) ? List.of() : changes(oldV, newV, STATUS_INTERNAL_KEYS);
        } else {
            kind = VIEW_ACTIONS.contains(action) ? "VIEW"
                    : action != null && (action.contains("DOCUMENT") || action.contains("PHOTO") || action.contains("POD_UPLOADED")
                            || action.contains("POD_ATTACHED")) ? "FILE"
                    : action != null && (action.endsWith("_EDITED") || action.endsWith("_CHANGED")
                            || "STATUS_MANUAL_OVERRIDE".equals(action)) ? "EDIT" : "OTHER";
            title = TITLES.getOrDefault(action, label(action));
            changes = "VIEW".equals(kind) ? List.of() : changes(oldV, newV, Set.of());
            if ("STATUS_MANUAL_OVERRIDE".equals(action)) {
                remarks = Objects.toString(newV.get("remarks"), null);
            }
        }
        return new ShipmentActivityEntryResponse(r.getOccurredAt(), action, kind, title, r.getDescription(),
                userName, r.getUsername(), actor == null ? null : actor.branchName(), location, remarks, changes,
                r.getIpAddress(), r.getDevice());
    }

    private ShipmentActivityEntryResponse fromStatusHistory(ShipmentStatusHistory s,
                                                            Map<UUID, ActivityActorResolver.ActivityActor> actors,
                                                            Map<UUID, String> places, UUID companyId) {
        String status = s.getStatus().name();
        ActivityActorResolver.ActivityActor actor = actors.get(s.getChangedBy());
        boolean booked = "BOOKED".equals(status);
        List<Change> changes = booked || s.getPreviousStatus() == null ? List.of()
                : List.of(new Change("status", s.getPreviousStatus().name(), status));
        return new ShipmentActivityEntryResponse(s.getChangedAt(), "STATUS_" + status, booked ? "BOOKED" : "STATUS",
                booked ? "Booked" : "Status: " + label(status), null,
                actor == null ? null : actor.fullName(), null, actor == null ? null : actor.branchName(),
                placeName(s.getBranchId(), places, companyId), s.getRemarks(), changes, null, null);
    }

    private static boolean hasActivityFor(List<ActivityLog> rows, ShipmentStatusHistory s) {
        if (s.getStatus() == null || s.getChangedAt() == null) {
            return true; // nothing usable to show
        }
        String action = "STATUS_" + s.getStatus().name();
        for (ActivityLog r : rows) {
            if (action.equals(r.getAction()) && r.getOccurredAt() != null
                    && Duration.between(r.getOccurredAt(), s.getChangedAt()).abs().compareTo(SAME_STEP) <= 0) {
                return true;
            }
        }
        return false;
    }

    private static ShipmentActivityEntryResponse withoutMoney(ShipmentActivityEntryResponse e) {
        if (e.changes() == null || e.changes().stream().noneMatch(c -> MONEY_FIELDS.contains(c.field()))) {
            return e;
        }
        return new ShipmentActivityEntryResponse(e.occurredAt(), e.action(), e.kind(), e.title(), e.description(),
                e.userName(), e.userEmail(), e.userBranch(), e.location(), e.remarks(),
                e.changes().stream().filter(c -> !MONEY_FIELDS.contains(c.field())).toList(),
                e.ipAddress(), e.device());
    }

    /** Every field in either map, old and new side by side, skipping the given keys. */
    private static List<Change> changes(Map<String, Object> oldV, Map<String, Object> newV, Set<String> skip) {
        Set<String> keys = new LinkedHashSet<>(newV.keySet());
        keys.addAll(oldV.keySet());
        List<Change> out = new ArrayList<>();
        for (String k : keys) {
            if (!skip.contains(k)) {
                out.add(new Change(k, oldV.get(k), newV.get(k)));
            }
        }
        return out;
    }

    private String placeName(UUID branchId, Map<UUID, String> cache, UUID companyId) {
        if (branchId == null) {
            return null;
        }
        return cache.computeIfAbsent(branchId, id -> {
            try {
                return branchLookup.findBranch(id, companyId)
                        .map(b -> b.branchName() + (b.branchCode() == null ? "" : " (" + b.branchCode() + ")"))
                        .orElse(null);
            } catch (RuntimeException e) {
                log.warn("Could not resolve branch {} for shipment history", id, e);
                return null;
            }
        });
    }

    private Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> m = objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() { });
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static UUID asUuid(Object v) {
        try {
            return v == null ? null : UUID.fromString(v.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** IN_SCAN -> "In Scan". */
    static String label(String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (String w : code.replace("SHIPMENT_", "").split("_")) {
            if (w.isEmpty()) {
                continue;
            }
            if (b.length() > 0) {
                b.append(' ');
            }
            b.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return b.toString();
    }
}
