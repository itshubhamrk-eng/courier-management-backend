package com.courier.modules.manifest.domain;

import com.courier.modules.shipment.domain.FlowType;

import java.util.UUID;

/** Every field optional; null means "do not constrain" ({@code flowType} null = both flows).
 *  {@code dispatched} = only manifests that have left their branch, received since or not. */
public record ManifestCriteria(
        ManifestStatus status,
        UUID bookingBranchId,
        UUID deliveryBranchId,
        String search,
        FlowType flowType,
        boolean dispatched
) {
    /** The original shape, before MSRTC: no flow filter. */
    public ManifestCriteria(ManifestStatus status, UUID bookingBranchId, UUID deliveryBranchId, String search) {
        this(status, bookingBranchId, deliveryBranchId, search, null, false);
    }

    public static ManifestCriteria none() {
        return new ManifestCriteria(null, null, null, null, null, false);
    }
}
