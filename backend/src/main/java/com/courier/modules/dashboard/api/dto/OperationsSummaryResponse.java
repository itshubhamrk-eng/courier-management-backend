package com.courier.modules.dashboard.api.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Operations Dashboard: all-time count per pipeline stage, plus the same counts per branch
 * (a shipment is counted under the branch it is currently at, in that stage's status).
 */
public record OperationsSummaryResponse(List<StageCount> stages, List<BranchRow> branches) {

    public record StageCount(String stage, String label, long count) {
    }

    /** {@code counts} is keyed by stage code, every stage present (zero when none). */
    public record BranchRow(UUID branchId, String branchCode, String branchName, Map<String, Long> counts) {
    }
}
