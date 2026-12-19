package com.courier.modules.ewaybill.infrastructure;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderFactory;
import com.courier.modules.ewaybill.application.provider.GspAccount;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Locale;

/**
 * Builds the generic REST adapter ({@link EwayBillGspProvider}) for a company account whose
 * {@code gsp_provider} is {@code GENERIC}. The host comes from the deployment
 * ({@code app.ewaybill.gsp.endpoints.GENERIC.*}), the credentials from the account.
 *
 * <p>The generic adapter's field names are not any GSP's real contract (see its own doc).
 * When the GSP is chosen, its adapter is a new factory with its own {@code gspProvider()}.
 */
@Component
public class GenericGspProviderFactory implements EwayBillProviderFactory {

    static final String NAME = "GENERIC";

    private final EwayBillGspProperties properties;
    private final RestClient.Builder builder;

    public GenericGspProviderFactory(EwayBillGspProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        this.builder = builder;
    }

    @Override
    public String gspProvider() {
        return NAME;
    }

    @Override
    public EwayBillProvider create(GspAccount account) {
        EwayBillGspProperties.Endpoint endpoint = properties.getEndpoints().entrySet().stream()
                .filter(e -> e.getKey().toUpperCase(Locale.ROOT).equals(NAME))
                .map(java.util.Map.Entry::getValue).findFirst().orElse(null);
        String baseUrl = endpoint == null ? null
                : account.production() ? endpoint.getProductionBaseUrl() : endpoint.getSandboxBaseUrl();
        String env = account.production() ? "production" : "sandbox";
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("No " + env + " address is set up for GSP " + NAME
                    + " on this server (app.ewaybill.gsp.endpoints." + NAME + "." + env + "-base-url).");
        }
        if (isBlank(account.clientId()) || isBlank(account.clientSecret())) {
            throw new IllegalStateException("The E-Way Bill account for " + account.gstin()
                    + " needs a client ID and client secret.");
        }
        return new EwayBillGspProvider(new EwayBillGspProvider.Settings(NAME, baseUrl, account.clientId(),
                account.clientSecret(), account.username(), account.password(), account.gstin(),
                properties.getPartAPath(), properties.getPartBPath(), properties.getStatusPath(),
                properties.getCancelPath(), properties.getConnectTimeout(), properties.getReadTimeout()), builder);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
