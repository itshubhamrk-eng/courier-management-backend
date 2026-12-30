package com.courier.modules.crossing.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One receive scan at a hub, as the Hub Reports "Shipments Received" tab shows it. */
public record HubReceivedRow(
        Instant receivedAt,
        UUID shipmentId,
        String shipmentNumber,
        String trackingNumber,
        UUID manifestId,
        String manifestNumber,
        /** The branch that dispatched it here (the manifest's origin). */
        UUID fromBranchId,
        String toCity,
        UUID deliveryBranchId,
        Integer boxes,
        BigDecimal weight,
        UUID receivedById,
        String receivedByName
) {
}
