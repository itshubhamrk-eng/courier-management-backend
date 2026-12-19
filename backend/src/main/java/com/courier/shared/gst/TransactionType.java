package com.courier.shared.gst;

/** Whether billing and movement addresses differ (bill-to / ship-to, bill-from / dispatch-from). */
public enum TransactionType {
    REGULAR,
    BILL_TO_SHIP_TO,
    BILL_FROM_DISPATCH_FROM,
    COMBINATION
}
