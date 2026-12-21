package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.domain.EwayBillConsignor;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Customers for whom this company may, or may not, raise E-Way Bills by itself. COMPANY_ADMIN only. */
public interface EwayBillConsignorService {

    List<EwayBillConsignor> list();

    EwayBillConsignor create(Command command);

    EwayBillConsignor update(UUID id, Command command);

    /**
     * Internal, from a government refusal: notes that this customer issues e-invoices. Adds the
     * customer when missing and never changes whether they authorised the company.
     */
    void markEInvoice(UUID companyId, String gstin, String name);

    /** @param authorisedOn needed when {@code authorised} */
    record Command(String gstin, String name, boolean authorised, LocalDate authorisedOn, String authorisedNote,
                   boolean eInvoiceEnabled) {
    }
}
