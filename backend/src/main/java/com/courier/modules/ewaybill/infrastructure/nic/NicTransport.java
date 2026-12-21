package com.courier.modules.ewaybill.infrastructure.nic;

import java.util.Map;

/**
 * How one GSP carries the government's calls: its address, login, encryption and envelope.
 * {@link NicEwayBillClient} supplies the bodies and reads the replies, so a new GSP is one
 * implementation of this plus an {@code EwayBillProviderFactory}.
 */
public interface NicTransport {

    enum NicAction { GENERATE, UPDATE_VEHICLE, CANCEL, EXTEND, GET_BY_DOCUMENT, GET_DETAILS }

    /**
     * @param requestId one per attempt, for a GSP that takes a client request id
     * @return the reply's decrypted {@code data}
     * @throws NicTransportException for anything but a successful reply
     */
    Map<String, Object> send(NicAction action, Map<String, Object> body, String requestId);

    /** Logs in afresh, to test an account. @throws NicTransportException when it fails */
    void login();
}
