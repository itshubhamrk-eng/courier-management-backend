package com.courier.modules.ewaybill.domain;

import com.courier.modules.shipment.domain.ShipmentStatus;

import java.time.Instant;
import java.util.UUID;

/** One line of the E-Way Bill Monitor. */
public record EwayBillMonitorRow(
        UUID billId, UUID shipmentId, String shipmentNumber, ShipmentStatus shipmentStatus, String consignorName,
        UUID bookingBranchId, String ewayBillNumber, EwayBillStatus status, Instant validUntil, Instant nextRetryAt,
        String lastError, EwayBillAttemptOutcome lastAttemptOutcome, boolean testBill) {
}
