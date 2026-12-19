package com.courier.modules.shipment.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentShortageReportServiceTest {

    private static final UUID OWN = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    @Test
    @DisplayName("a branch user always sees only their own branch, whatever branch they ask for")
    void branchUserIsPinnedToOwnBranch() {
        assertThat(ShipmentShortageReportService.effectiveBranch(false, OWN, OTHER)).isEqualTo(OWN);
        assertThat(ShipmentShortageReportService.effectiveBranch(false, OWN, null)).isEqualTo(OWN);
    }

    @Test
    @DisplayName("an admin (or a user with no branch) may filter by any branch, or see all")
    void adminChoosesBranch() {
        assertThat(ShipmentShortageReportService.effectiveBranch(true, OWN, OTHER)).isEqualTo(OTHER);
        assertThat(ShipmentShortageReportService.effectiveBranch(true, OWN, null)).isNull();
        assertThat(ShipmentShortageReportService.effectiveBranch(false, null, OTHER)).isEqualTo(OTHER);
    }

    @Test
    @DisplayName("the date range covers whole India days; open-ended when a date is missing")
    void dateRangeInIndia() {
        var range = ShipmentShortageReportService.range(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 16));
        assertThat(range.from()).isEqualTo(Instant.parse("2026-12-15T18:30:00Z"));
        assertThat(range.to()).isEqualTo(Instant.parse("2026-12-16T18:30:00Z"));
        var open = ShipmentShortageReportService.range(null, null);
        assertThat(open.from()).isEqualTo(Instant.EPOCH);
        assertThat(open.to()).isAfter(Instant.parse("2100-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("a parent-customer filter limits rows to that group; without one every customer counts")
    void customerScopeFromGroup() {
        UUID parent = UUID.randomUUID();
        var group = ShipmentShortageReportService.customerScope(java.util.List.of(parent, OTHER));
        assertThat(group.all()).isFalse();
        assertThat(group.ids()).containsExactly(parent, OTHER);

        var everyone = ShipmentShortageReportService.customerScope(null);
        assertThat(everyone.all()).isTrue();
        assertThat(everyone.ids()).isNotEmpty();
    }
}
