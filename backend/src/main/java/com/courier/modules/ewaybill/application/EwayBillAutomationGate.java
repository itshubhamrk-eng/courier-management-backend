package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillConsignor;
import com.courier.modules.ewaybill.domain.EwayBillConsignorRepository;
import com.courier.modules.ewaybill.domain.EwayBillDocumentType;
import com.courier.modules.ewaybill.domain.EwayBillItem;
import com.courier.shared.gst.Gstin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Whether this system may raise a booking's Part-A by itself. When it may not, the desk types
 * the number of a bill made elsewhere. Only applies once the company has a GSP account enabled;
 * without one everything stays as it was.
 */
@Component
public class EwayBillAutomationGate {

    /** The government's code for "supplier is enabled for e-invoice, make the bill from it". */
    public static final String E_INVOICE_SUPPLIER = "720";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final EwayBillProviderResolver resolver;
    private final EwayBillConsignorRepository consignors;
    private final EwayBillPreflight preflight;
    private final Clock clock;

    @Autowired
    public EwayBillAutomationGate(EwayBillProviderResolver resolver, EwayBillConsignorRepository consignors,
                                  EwayBillPreflight preflight) {
        this(resolver, consignors, preflight, Clock.systemUTC());
    }

    EwayBillAutomationGate(EwayBillProviderResolver resolver, EwayBillConsignorRepository consignors,
                           EwayBillPreflight preflight, Clock clock) {
        this.resolver = resolver;
        this.consignors = consignors;
        this.preflight = preflight;
        this.clock = clock;
    }

    /** @return empty when the bill may be raised, otherwise what to tell the desk */
    public Optional<String> refusal(UUID companyId, EwayBill bill, List<EwayBillItem> lines, int invoiceCount) {
        if (!resolver.hasEnabledAccount(companyId)) {
            return Optional.empty();
        }
        if (invoiceCount > 1) {
            return Optional.of("This booking has more than one invoice. Make the E-Way Bills on the portal and enter "
                    + "the number.");
        }
        String gstin = Gstin.normalize(bill.getConsignorGstin());
        if (gstin != null && !Gstin.isUnregistered(gstin)) {
            EwayBillConsignor sender = consignors.findByGstinWithinCompany(gstin, companyId).orElse(null);
            if (sender != null && sender.isEInvoiceEnabled() && isTaxInvoice(bill)) {
                return Optional.of(eInvoiceMessage(bill));
            }
            if (sender == null || !sender.isAuthorised()) {
                return Optional.of(nameOf(bill) + " has not authorised us to make E-Way Bills. Enter the E-Way Bill "
                        + "number.");
            }
        }
        EwayBillPreflight.Result checked = preflight.check(bill, lines, LocalDate.now(clock.withZone(INDIA)));
        return checked.ok() ? Optional.empty() : Optional.of(checked.summary());
    }

    public static String eInvoiceMessage(EwayBill bill) {
        return nameOf(bill) + " uses e-invoicing, so the E-Way Bill must come from their e-invoice. Enter the E-Way "
                + "Bill number.";
    }

    private static boolean isTaxInvoice(EwayBill bill) {
        return bill.getDocumentType() == null || bill.getDocumentType() == EwayBillDocumentType.INVOICE;
    }

    private static String nameOf(EwayBill bill) {
        String name = bill.getConsignorName();
        return name == null || name.isBlank() ? bill.getConsignorGstin() : name.trim();
    }
}
