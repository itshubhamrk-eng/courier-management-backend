package com.courier.modules.ewaybill.infrastructure.nic;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.FailureKind;

/** A call that did not succeed. The message is shown to staff, so it must not hold a secret. */
public class NicTransportException extends RuntimeException {

    private final FailureKind kind;
    private final String errorCode;

    public NicTransportException(FailureKind kind, String errorCode, String message) {
        super(message);
        this.kind = kind;
        this.errorCode = errorCode;
    }

    public FailureKind kind() {
        return kind;
    }

    public String errorCode() {
        return errorCode;
    }

    /** What staff see: the message, with the government's code for the helpdesk. */
    String reason() {
        String text = getMessage() == null || getMessage().isBlank() ? "The E-Way Bill system gave no reason"
                : getMessage();
        return errorCode == null ? text : text + " (" + errorCode + ")";
    }
}
