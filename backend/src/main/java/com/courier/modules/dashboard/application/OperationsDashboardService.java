package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.OperationsStageDetailResponse;
import com.courier.modules.dashboard.api.dto.OperationsSummaryResponse;

import java.time.LocalDate;
import java.util.UUID;

public interface OperationsDashboardService {

    /** Stage counts, company-wide and per branch; all-time unless a booking-date range is given.
     *  {@code branchId} keeps only shipments that branch has to act on. */
    OperationsSummaryResponse summary(UUID branchId, LocalDate from, LocalDate to);

    /** LR cards of one stage grouped by branch. */
    default OperationsStageDetailResponse detail(OperationsStage stage, UUID branchId, LocalDate from, LocalDate to) {
        return detail(stage, branchId, from, to, false);
    }

    /** {@code uncapped} lifts the per-branch LR card cap — the report's Excel export needs every shipment. */
    OperationsStageDetailResponse detail(OperationsStage stage, UUID branchId, LocalDate from, LocalDate to,
                                         boolean uncapped);
}
