package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubOutScanRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HubOutScanCheckAdapterTest {

    @Mock private HubOutScanRepository hubOutScanRepository;

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID MANIFEST = UUID.randomUUID();

    @Test
    @DisplayName("allScanned is false while a shipment still has a package not out-scanned")
    void falseWhenAPackageIsMissing() {
        UUID s1 = UUID.randomUUID();
        when(hubOutScanRepository.findScannedPackages(eq(COMPANY), eq(MANIFEST), anyList()))
                .thenReturn(List.<Object[]>of(new Object[]{s1, 1}));

        assertThat(new HubOutScanCheckAdapter(hubOutScanRepository)
                .allScanned(COMPANY, MANIFEST, Map.of(s1, 2))).isFalse();
    }

    @Test
    @DisplayName("allScanned is true once every package of every shipment is out-scanned")
    void trueWhenEveryPackageScanned() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        when(hubOutScanRepository.findScannedPackages(eq(COMPANY), eq(MANIFEST), anyList()))
                .thenReturn(List.<Object[]>of(new Object[]{s1, 1}, new Object[]{s1, 2}, new Object[]{s2, 1}));

        assertThat(new HubOutScanCheckAdapter(hubOutScanRepository)
                .allScanned(COMPANY, MANIFEST, Map.of(s1, 2, s2, 1))).isTrue();
    }
}
