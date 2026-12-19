package com.courier.modules.ewaybill.domain;

/**
 * Why an issued E-Way Bill is cancelled. These are this system's names for the reasons the
 * E-Way Bill system offers; each adapter maps them to its API's own codes (to be confirmed
 * against the chosen GSP's documentation).
 */
public enum EwayBillCancelReason {
    DUPLICATE,
    ORDER_CANCELLED,
    DATA_ENTRY_MISTAKE,
    /** Needs remarks saying why. */
    OTHERS
}
