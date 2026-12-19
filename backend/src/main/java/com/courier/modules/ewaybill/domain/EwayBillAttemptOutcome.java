package com.courier.modules.ewaybill.domain;

/** How the latest call to the provider for a bill ended. */
public enum EwayBillAttemptOutcome {
    /** Claimed and being made now. A claim older than the stale limit counts as {@link #UNKNOWN}. */
    IN_FLIGHT,
    SUCCESS,
    /** The provider answered and refused. Retrying the same data will not help. */
    REJECTED,
    /** No answer (timeout, connection dropped after sending): the call may have gone through. */
    UNKNOWN,
    /** Failed before or without reaching the provider (no account, bad configuration, bug). */
    ERROR
}
