package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubOutScan;
import com.courier.modules.crossing.domain.HubOutScanRepository;
import com.courier.modules.manifest.domain.HubOutScanRecordPort;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Lets Manifest record hub out-scans without depending on Crossing's entities. Same
 *  consumer-owns-the-port arrangement as {@link HubOutScanCheckAdapter}. companyId is
 *  stamped on save by {@code CompanyEntityListener}. */
@Component
@RequiredArgsConstructor
public class HubOutScanRecordAdapter implements HubOutScanRecordPort {

    private final HubOutScanRepository hubOutScanRepository;
    private final AuditService auditService;

    @Override
    @Transactional
    public void record(UUID manifestId, String manifestNumber, UUID hubBranchId,
                       List<UUID> shipmentIds, UUID scannedBy) {
        for (UUID shipmentId : shipmentIds) {
            hubOutScanRepository.save(HubOutScan.builder()
                    .manifestId(manifestId)
                    .shipmentId(shipmentId)
                    .hubBranchId(hubBranchId)
                    .scannedBy(scannedBy)
                    .scannedAt(Instant.now())
                    .build());
            auditService.record(AuditAction.HUB_OUT_SCANNED, "Shipment", shipmentId,
                    Map.of("manifestId", manifestId.toString(), "manifestNumber", manifestNumber,
                            "hubBranchId", hubBranchId.toString()));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public int countScanned(UUID companyId, UUID manifestId) {
        return (int) hubOutScanRepository.countByCompanyIdAndManifestId(companyId, manifestId);
    }
}
