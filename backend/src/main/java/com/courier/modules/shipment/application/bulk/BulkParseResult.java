package com.courier.modules.shipment.application.bulk;

import java.util.List;

/** What reading a Bulk Booking file gave: its rows, or why the file as a whole could not be used. */
public record BulkParseResult(List<BulkRow> rows, List<String> fileErrors) {

    static BulkParseResult error(String message) {
        return new BulkParseResult(List.of(), List.of(message));
    }
}
