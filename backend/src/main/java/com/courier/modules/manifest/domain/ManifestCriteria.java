package com.courier.modules.manifest.domain;

import com.courier.modules.shipment.domain.FlowType;

import java.time.LocalDate;
import java.util.UUID;

/** Every field optional; null means "do not constrain" ({@code flowType} null = both flows).
 *  {@code dispatched} = only manifests that have left their branch, received since or not.
 *  {@code createdFrom}/{@code createdTo} = created on these India-time days, both ends included. */
public record ManifestCriteria(
        ManifestStatus status,
        UUID bookingBranchId,
        UUID deliveryBranchId,
        String search,
        FlowType flowType,
        boolean dispatched,
        LocalDate createdFrom,
        LocalDate createdTo
) {
    /** The original shape, before MSRTC: no flow filter. */
    public ManifestCriteria(ManifestStatus status, UUID bookingBranchId, UUID deliveryBranchId, String search) {
        this(status, bookingBranchId, deliveryBranchId, search, null, false);
    }

    /** The shape before the Hub Reports created-date filter. */
    public ManifestCriteria(ManifestStatus status, UUID bookingBranchId, UUID deliveryBranchId, String search,
                            FlowType flowType, boolean dispatched) {
        this(status, bookingBranchId, deliveryBranchId, search, flowType, dispatched, null, null);
    }

    public static ManifestCriteria none() {
        return new ManifestCriteria(null, null, null, null, null, false);
    }
}
