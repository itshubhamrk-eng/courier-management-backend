package com.courier.modules.customer.application.command;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;

/**
 * What every location row of a customer import shares.
 *
 * @param companyName      the firm's name; each customer is named "{companyName} - {code} {city}"
 * @param codePrefix       customer code prefix; each customer's code is "{prefix}-{location code}"
 * @param mobile           used for every row without its own Mobile column value (may be shared
 *                         by the firm's locations — same PAN)
 * @param paymentMode      default payment mode, e.g. CREDIT for a TBB customer
 * @param billingFrequency billing cycle for CREDIT customers
 */
public record CustomerImportOptions(
        String companyName,
        String codePrefix,
        String mobile,
        CustomerPaymentMode paymentMode,
        BillingFrequency billingFrequency
) {
}
