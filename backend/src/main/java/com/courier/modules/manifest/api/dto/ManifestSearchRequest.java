package com.courier.modules.manifest.api.dto;

import com.courier.modules.manifest.domain.ManifestStatus;
import com.courier.modules.shipment.domain.FlowType;

import java.time.LocalDate;
import java.util.UUID;

public record ManifestSearchRequest(
        ManifestStatus status,
        UUID bookingBranchId,
        UUID deliveryBranchId,
        String search,
        FlowType flowType,
        /** true = every manifest that has left its branch, received since or not (DISPATCHED + COMPLETED). */
        Boolean dispatched,
        /** Created on or after this India-time day. */
        LocalDate createdFrom,
        /** Created on or before this India-time day. */
        LocalDate createdTo
) {
    public static ManifestSearchRequest empty() {
        return new ManifestSearchRequest(null, null, null, null, null, null, null, null);
    }
}
