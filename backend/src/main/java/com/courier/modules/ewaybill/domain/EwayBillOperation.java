package com.courier.modules.ewaybill.domain;

/** A kind of call made to an E-Way Bill provider. */
public enum EwayBillOperation {
    PART_A,
    PART_B,
    CANCEL,
    /** Looking an already-raised bill up by its document, before retrying a Part-A whose
     *  earlier attempt timed out. */
    LOOKUP,
    /** Asking for a longer validity. */
    EXTEND,
    /** Reading a bill's current state from the provider. */
    STATUS
}
