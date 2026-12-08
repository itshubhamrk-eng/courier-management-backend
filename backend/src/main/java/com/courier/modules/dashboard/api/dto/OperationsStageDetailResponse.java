package com.courier.modules.dashboard.api.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** LR cards of one Operations Dashboard stage, grouped by the branch the shipments are currently at. */
public record OperationsStageDetailResponse(String stage, String label, long total, List<BranchGroup> groups) {

    /** {@code count} is the branch's real total; {@code lrs} is capped, {@code truncated} says so. */
    public record BranchGroup(UUID branchId, String branchCode, String branchName, long count,
                              boolean truncated, List<LrCard> lrs) {
    }

    public record LrCard(UUID id, String shipmentNumber, String trackingNumber, LocalDate bookingDate,
                         String status, String senderName, String receiverName, String fromCity,
                         String toCity, Integer numberOfPackages) {
    }
}
