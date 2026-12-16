package com.courier.modules.shipment.domain;

import java.time.Instant;
import java.util.UUID;

/** One line of the Short Shipment Report: a shortage with its shipment's and manifest's branches. */
public record ShortageReportRow(
        UUID id, Instant reportedAt, String manifestNumber, UUID fromBranchId, UUID receivingBranchId,
        String trackingNumber, String shipmentNumber, UUID shipmentId, UUID bookingBranchId, UUID deliveryBranchId,
        Integer packagesScanned, Integer packagesTotal, String ticketNumber, Instant receivedAt, UUID receivedBranchId,
        ShipmentStatus shipmentStatus) {
}
