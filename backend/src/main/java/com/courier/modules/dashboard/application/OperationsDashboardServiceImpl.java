package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.OperationsStageDetailResponse;
import com.courier.modules.dashboard.api.dto.OperationsStageDetailResponse.BranchGroup;
import com.courier.modules.dashboard.api.dto.OperationsStageDetailResponse.LrCard;
import com.courier.modules.dashboard.api.dto.OperationsSummaryResponse;
import com.courier.modules.dashboard.api.dto.OperationsSummaryResponse.BranchRow;
import com.courier.modules.dashboard.api.dto.OperationsSummaryResponse.StageCount;
import com.courier.modules.dashboard.domain.DashboardBranchDirectoryPort;
import com.courier.modules.dashboard.domain.DashboardBranchDirectoryPort.BranchRef;
import com.courier.modules.pod.application.PodVerificationService;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentRepository.OperationsRow;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OperationsDashboardServiceImpl implements OperationsDashboardService {

    /** LR cards returned per branch group; the group's own count is always the real total. */
    static final int MAX_CARDS_PER_BRANCH = 100;
    private static final int POD_LOOKUP_CHUNK = 1000;

    private final ShipmentRepository shipmentRepository;
    private final PodVerificationService podVerificationService;
    private final DashboardBranchDirectoryPort branchDirectory;

    @Override
    @Transactional(readOnly = true)
    public OperationsSummaryResponse summary(UUID branchId, LocalDate from, LocalDate to) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<StageCount> stages = new ArrayList<>();
        Map<UUID, Map<String, Long>> perBranch = new LinkedHashMap<>();
        for (OperationsStage stage : OperationsStage.values()) {
            List<OperationsRow> rows = rowsFor(companyId, stage, branchId, from, to);
            stages.add(new StageCount(stage.name(), stage.label(), rows.size()));
            for (OperationsRow r : rows) {
                perBranch.computeIfAbsent(stage.actingBranch(r), k -> emptyCounts())
                        .merge(stage.name(), 1L, Long::sum);
            }
        }
        Map<UUID, BranchRef> refs = lookup(perBranch.keySet(), companyId);
        perBranch = mergeUnresolved(perBranch, refs, (a, b) -> {
            a.replaceAll((k, v) -> v + b.get(k));
            return a;
        });
        List<BranchRow> branches = perBranch.entrySet().stream()
                .map(e -> new BranchRow(e.getKey(), code(refs, e.getKey()), name(refs, e.getKey()), e.getValue()))
                .sorted(Comparator.comparing(BranchRow::branchName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new OperationsSummaryResponse(stages, branches);
    }

    @Override
    @Transactional(readOnly = true)
    public OperationsStageDetailResponse detail(OperationsStage stage, UUID branchId, LocalDate from, LocalDate to,
                                                boolean uncapped) {
        UUID companyId = CompanyContext.requireCompanyId();
        List<OperationsRow> rows = rowsFor(companyId, stage, branchId, from, to);
        Map<UUID, List<OperationsRow>> byBranch = new LinkedHashMap<>();
        for (OperationsRow r : rows) {
            byBranch.computeIfAbsent(stage.actingBranch(r), k -> new ArrayList<>()).add(r);
        }
        Map<UUID, BranchRef> refs = lookup(byBranch.keySet(), companyId);
        byBranch = mergeUnresolved(byBranch, refs, (a, b) -> {
            a.addAll(b);
            return a;
        });
        List<BranchGroup> groups = byBranch.entrySet().stream()
                .map(e -> {
                    List<OperationsRow> list = e.getValue();
                    int cap = uncapped ? Integer.MAX_VALUE : MAX_CARDS_PER_BRANCH;
                    List<LrCard> cards = list.stream().limit(cap).map(this::card).toList();
                    return new BranchGroup(e.getKey(), code(refs, e.getKey()), name(refs, e.getKey()),
                            list.size(), list.size() > cap, cards);
                })
                .sorted(Comparator.comparingLong(BranchGroup::count).reversed()
                        .thenComparing(BranchGroup::branchName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new OperationsStageDetailResponse(stage.name(), stage.label(), rows.size(), groups);
    }

    private List<OperationsRow> rowsFor(UUID companyId, OperationsStage stage, UUID branchId,
                                        LocalDate from, LocalDate to) {
        List<OperationsRow> rows = shipmentRepository.findOperationsRows(companyId, stage.statuses()).stream()
                .filter(r -> (from == null || !r.getBookingDate().isBefore(from))
                        && (to == null || !r.getBookingDate().isAfter(to))
                        && (branchId == null || branchId.equals(stage.actingBranch(r))))
                .toList();
        if (stage != OperationsStage.PENDING_POD_UPLOAD || rows.isEmpty()) {
            return rows;
        }
        // Pending upload = delivered and never had a POD verification run at all.
        Set<UUID> withPod = new HashSet<>();
        for (int i = 0; i < rows.size(); i += POD_LOOKUP_CHUNK) {
            List<UUID> ids = rows.subList(i, Math.min(rows.size(), i + POD_LOOKUP_CHUNK)).stream()
                    .map(OperationsRow::getId).toList();
            withPod.addAll(podVerificationService.latestByShipmentIds(ids).keySet());
        }
        return rows.stream().filter(r -> !withPod.contains(r.getId())).toList();
    }

    private LrCard card(OperationsRow r) {
        return new LrCard(r.getId(), r.getShipmentNumber(), r.getTrackingNumber(), r.getBookingDate(),
                r.getStatus().name(), r.getSenderName(), r.getReceiverName(), r.getFromCity(), r.getToCity(),
                r.getNumberOfPackages());
    }

    /** Branch ids the directory does not know (deleted, or not a branch) collapse into one null-keyed
     *  "Unassigned branch" entry instead of several identically-labelled ones. */
    private static <V> Map<UUID, V> mergeUnresolved(Map<UUID, V> in, Map<UUID, BranchRef> refs,
                                                    java.util.function.BinaryOperator<V> merge) {
        Map<UUID, V> out = new LinkedHashMap<>();
        for (Map.Entry<UUID, V> e : in.entrySet()) {
            UUID key = e.getKey() != null && refs.containsKey(e.getKey()) ? e.getKey() : null;
            out.merge(key, e.getValue(), merge);
        }
        return out;
    }

    private static Map<String, Long> emptyCounts() {
        Map<String, Long> m = new LinkedHashMap<>();
        for (OperationsStage s : OperationsStage.values()) {
            m.put(s.name(), 0L);
        }
        return m;
    }

    private Map<UUID, BranchRef> lookup(Set<UUID> ids, UUID companyId) {
        Set<UUID> real = new HashSet<>(ids);
        real.remove(null);
        return real.isEmpty() ? Map.of() : branchDirectory.findBranches(real, companyId);
    }

    private static String code(Map<UUID, BranchRef> refs, UUID id) {
        BranchRef ref = id == null ? null : refs.get(id);
        return ref == null ? null : ref.branchCode();
    }

    private static String name(Map<UUID, BranchRef> refs, UUID id) {
        BranchRef ref = id == null ? null : refs.get(id);
        return ref == null ? "Unassigned branch" : ref.branchName();
    }
}
