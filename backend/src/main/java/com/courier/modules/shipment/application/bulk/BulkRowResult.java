package com.courier.modules.shipment.application.bulk;

import java.util.UUID;

/** What booking one row did: the shipment it made, or why it made none. */
public record BulkRowResult(int rowNo, UUID shipmentId, String shipmentNumber, String error) {

    static BulkRowResult booked(int rowNo, UUID shipmentId, String shipmentNumber) {
        return new BulkRowResult(rowNo, shipmentId, shipmentNumber, null);
    }

    static BulkRowResult failed(int rowNo, String error) {
        return new BulkRowResult(rowNo, null, null, error);
    }
}
