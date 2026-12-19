package com.courier.modules.ewaybill.application.provider;

/**
 * Builds an {@link EwayBillProvider} for one company's GSP account. One implementation per
 * GSP; {@code company_ewaybill_config.gsp_provider} names which one an account uses
 * (case-insensitive). A new GSP is a new factory bean, with no change elsewhere.
 */
public interface EwayBillProviderFactory {

    /** The {@code gsp_provider} value this factory serves, e.g. {@code GENERIC}. */
    String gspProvider();

    /**
     * @throws IllegalStateException the deployment lacks what this GSP needs (e.g. its base
     *         URL); the message is shown to the company admin, so it must not hold a secret
     */
    EwayBillProvider create(GspAccount account);
}
