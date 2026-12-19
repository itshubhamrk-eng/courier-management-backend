package com.courier.modules.shipment.application.bulk;

/** Which kind of Bulk Booking file: one TBB customer for every row, or cash rows each with its own sender. */
public enum BulkMode {
    TBB,
    CASH
}
