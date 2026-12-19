package com.courier.shared.gst;

/**
 * Reason for the movement (Form GST EWB-01 "transaction / sub-supply type"). Names only;
 * the code each maps to in the E-Way Bill API is settled when the GSP integration is built.
 */
public enum SubSupplyType {
    SUPPLY,
    IMPORT,
    EXPORT,
    JOB_WORK,
    FOR_OWN_USE,
    JOB_WORK_RETURNS,
    SALES_RETURN,
    OTHERS,
    SKD_CKD_LOTS,
    LINE_SALES,
    RECIPIENT_NOT_KNOWN,
    EXHIBITION_OR_FAIRS
}
