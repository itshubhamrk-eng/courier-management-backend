package com.courier.modules.ewaybill.domain;

/** The lists of the E-Way Bill Monitor. Cancelled bills are in none of them. */
public enum EwayBillMonitorView {
    /** Refused, or not known whether it went through: a person must act. */
    NEEDS_CORRECTION,
    /** Tried again by itself. */
    WAITING_RETRY,
    /** Validity ends within a day or has ended, with the goods still on their way. */
    EXPIRING,
    /** Has a number but no vehicle, and the goods have left or Part-A is close to lapsing. */
    NO_VEHICLE,
    /** The shipment was cancelled but its bill still stands. */
    SHIPMENT_CANCELLED,
    ALL
}
