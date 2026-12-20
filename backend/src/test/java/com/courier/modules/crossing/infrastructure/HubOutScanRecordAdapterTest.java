package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubOutScan;
import com.courier.modules.crossing.domain.HubOutScanRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HubOutScanRecordAdapterTest {

    @Mock private HubOutScanRepository hubOutScanRepository;
    @Mock private AuditService auditService;

    @Test
    @DisplayName("record saves one row per package of each shipment and audits each shipment")
    void recordSavesOneRowPerShipmentAndAudits() {
        HubOutScanRecordAdapter adapter = new HubOutScanRecordAdapter(hubOutScanRepository, auditService);
        UUID manifestId = UUID.randomUUID();
        UUID hub = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();

        java.util.Map<UUID, Integer> packages = new java.util.LinkedHashMap<>();
        packages.put(s1, 1);
        packages.put(s2, 2);
        adapter.record(manifestId, "MAN-1", hub, packages, user);

        ArgumentCaptor<HubOutScan> captor = ArgumentCaptor.forClass(HubOutScan.class);
        verify(hubOutScanRepository, times(3)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(HubOutScan::getShipmentId).containsExactly(s1, s2, s2);
        assertThat(captor.getAllValues()).extracting(HubOutScan::getPackageNo).containsExactly(1, 1, 2);
        assertThat(captor.getAllValues()).allSatisfy(s -> {
            assertThat(s.getManifestId()).isEqualTo(manifestId);
            assertThat(s.getHubBranchId()).isEqualTo(hub);
            assertThat(s.getScannedBy()).isEqualTo(user);
            assertThat(s.getScannedAt()).isNotNull();
        });
        for (UUID id : List.of(s1, s2)) {
            verify(auditService).record(AuditAction.HUB_OUT_SCANNED, "Shipment", id,
                    Map.of("manifestId", manifestId.toString(), "manifestNumber", "MAN-1",
                            "hubBranchId", hub.toString()));
        }
    }

    @Test
    @DisplayName("countScanned reads the repository")
    void countScannedReadsRepository() {
        HubOutScanRecordAdapter adapter = new HubOutScanRecordAdapter(hubOutScanRepository, auditService);
        UUID company = UUID.randomUUID();
        UUID manifestId = UUID.randomUUID();
        when(hubOutScanRepository.countShipments(company, manifestId)).thenReturn(3L);

        assertThat(adapter.countScanned(company, manifestId)).isEqualTo(3);
    }
}
