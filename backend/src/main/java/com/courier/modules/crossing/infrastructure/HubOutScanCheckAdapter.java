package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubOutScanRepository;
import com.courier.modules.manifest.domain.HubOutScanCheckPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Answers Manifest's "has every shipment on this hub-originated manifest been
 *  out-scanned yet" question. See {@code CrossingBranchDirectory} for the identical
 *  consumer-owns-the-port arrangement this mirrors. */
@Component
@RequiredArgsConstructor
public class HubOutScanCheckAdapter implements HubOutScanCheckPort {

    private final HubOutScanRepository hubOutScanRepository;

    @Override
    @Transactional(readOnly = true)
    public boolean allScanned(UUID companyId, UUID manifestId, Map<UUID, Integer> packagesByShipment) {
        if (packagesByShipment == null || packagesByShipment.isEmpty()) {
            return true;
        }
        Map<UUID, Set<Integer>> scanned = new HashMap<>();
        for (Object[] row : hubOutScanRepository.findScannedPackages(
                companyId, manifestId, List.copyOf(packagesByShipment.keySet()))) {
            scanned.computeIfAbsent((UUID) row[0], k -> new HashSet<>()).add((Integer) row[1]);
        }
        return packagesByShipment.entrySet().stream().allMatch(e -> {
            Set<Integer> got = scanned.getOrDefault(e.getKey(), Set.of());
            int packages = e.getValue() == null || e.getValue() < 1 ? 1 : e.getValue();
            for (int n = 1; n <= packages; n++) {
                if (!got.contains(n)) return false;
            }
            return true;
        });
    }
}
