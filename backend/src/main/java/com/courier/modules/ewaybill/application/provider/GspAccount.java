package com.courier.modules.ewaybill.application.provider;

import java.util.UUID;

/**
 * One company's GSP account for one GSTIN, decrypted, as a provider factory needs it.
 * Never logged and never returned to a client; {@link #toString()} leaves the secrets out.
 */
public record GspAccount(UUID configId, Long configVersion, UUID companyId, String gstin, boolean production,
                         String gspProvider, String transporterId, String username, String password,
                         String clientId, String clientSecret) {

    @Override
    public String toString() {
        return "GspAccount[configId=" + configId + ", gstin=" + gstin + ", production=" + production
                + ", gspProvider=" + gspProvider + "]";
    }
}
