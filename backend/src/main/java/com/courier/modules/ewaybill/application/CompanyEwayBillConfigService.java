package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.EwayBillApiMode;

import java.util.List;
import java.util.UUID;

/**
 * A company's E-Way Bill GSP accounts, one per GSTIN. COMPANY_ADMIN only. Secrets are
 * write-only: a blank secret on save keeps the stored one.
 */
public interface CompanyEwayBillConfigService {

    List<CompanyEwayBillConfig> list();

    CompanyEwayBillConfig create(Command command);

    CompanyEwayBillConfig update(UUID id, Command command);

    /**
     * Logs in to the GSP with a saved account and does nothing else. A login that works lifts
     * the block on an account whose login was refused before. The message never holds a secret.
     */
    com.courier.modules.ewaybill.application.provider.EwayBillProvider.ConnectionResult testConnection(UUID id);

    /**
     * @param apiPassword  blank keeps the stored one
     * @param clientSecret blank keeps the stored one
     */
    record Command(String gstin, boolean enabled, EwayBillApiMode mode, String gspProvider, String transporterId,
                   String apiUsername, String apiPassword, String clientId, String clientSecret, String remarks) {

        boolean hasNewApiPassword() {
            return apiPassword != null && !apiPassword.isBlank();
        }

        boolean hasNewClientSecret() {
            return clientSecret != null && !clientSecret.isBlank();
        }
    }
}
