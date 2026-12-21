package com.courier.modules.ewaybill.application.provider;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether this server may use a GSP's test (sandbox) environment. Off unless switched on: a
 * bill from there has no legal meaning, and goods must never travel on one by mistake.
 */
@Component
public class EwayBillSandboxPolicy {

    public static final String REFUSAL = "This is a test account, and test accounts are switched off on this server. "
            + "Set the account to Production.";

    private final boolean allowed;

    public EwayBillSandboxPolicy(@Value("${app.ewaybill.allow-sandbox:false}") boolean allowed) {
        this.allowed = allowed;
    }

    public boolean refuses(boolean production) {
        return !production && !allowed;
    }
}
