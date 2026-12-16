package com.courier.modules.shipment.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PackageScanTallyTest {

    @Test
    void countsEachPackageOnceEvenWhenScannedTwice() {
        PackageScanTally tally = PackageScanTally.of(List.of("AWB1-001", "AWB1-002", "AWB1-002"));
        assertThat(tally.scannedCount("AWB1")).isEqualTo(2);
    }

    @Test
    void shipmentIsCompleteOnlyWhenEveryPackageIsScanned() {
        PackageScanTally tally = PackageScanTally.of(List.of("AWB1-001", "AWB1-003"));
        assertThat(tally.isComplete("AWB1", 3)).isFalse();
        assertThat(PackageScanTally.of(List.of("AWB1-001", "AWB1-002", "AWB1-003")).isComplete("AWB1", 3)).isTrue();
    }

    @Test
    void packageNumbersAboveTheShipmentsCountDoNotCount() {
        PackageScanTally tally = PackageScanTally.of(List.of("AWB1-001", "AWB1-005"));
        assertThat(tally.isComplete("AWB1", 2)).isFalse();
        assertThat(tally.scannedCount("AWB1", 2)).isEqualTo(1);
    }

    @Test
    void plainAwbScanCountsAsTheOnlyPackageOfASinglePackageShipment() {
        PackageScanTally tally = PackageScanTally.of(List.of("AWB9"));
        assertThat(tally.isComplete("AWB9", 1)).isTrue();
        assertThat(tally.isComplete("AWB9", 2)).isFalse();
    }

    @Test
    void scannedPackageNumbersAreListedPerShipment() {
        PackageScanTally tally = PackageScanTally.of(List.of(" awb1-002 ", "AWB1-001"));
        assertThat(tally.packagesOf("AWB1", 3)).containsExactly(1, 2);
    }
}
