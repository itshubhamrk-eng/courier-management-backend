package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillConsignor;
import com.courier.modules.ewaybill.domain.EwayBillConsignorRepository;
import com.courier.modules.ewaybill.domain.EwayBillDocumentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EwayBillAutomationGateTest {

    private static final UUID COMPANY = UUID.randomUUID();

    private final EwayBillProviderResolver resolver = mock(EwayBillProviderResolver.class);
    private final EwayBillConsignorRepository consignors = mock(EwayBillConsignorRepository.class);
    private final EwayBillAutomationGate gate = new EwayBillAutomationGate(resolver, consignors,
            new EwayBillPreflight(), Clock.fixed(EwayBillPreflightTest.TODAY.atTime(6, 0).toInstant(ZoneOffset.UTC),
            ZoneOffset.UTC));
    private final EwayBill bill = EwayBillPreflightTest.validBill();

    @BeforeEach
    void account() {
        when(resolver.hasEnabledAccount(COMPANY)).thenReturn(true);
        bill.setConsignorName("Sender Traders");
    }

    private void listed(boolean authorised, boolean eInvoice) {
        EwayBillConsignor c = new EwayBillConsignor();
        c.setGstin(bill.getConsignorGstin());
        c.setName("Sender Traders Pvt Ltd");
        c.setAuthorised(authorised);
        c.setAuthorisedOn(LocalDate.now());
        c.setEInvoiceEnabled(eInvoice);
        when(consignors.findByGstinWithinCompany(bill.getConsignorGstin(), COMPANY)).thenReturn(Optional.of(c));
    }

    private Optional<String> refusal(int invoices) {
        return gate.refusal(COMPANY, bill, List.of(EwayBillPreflightTest.validLine()), invoices);
    }

    @Test
    void severalInvoicesNeedTypedNumber() {
        listed(true, false);
        assertThat(refusal(2)).contains("This booking has more than one invoice. Make the E-Way Bills on the portal "
                + "and enter the number.");
    }

    @Test
    void eInvoiceSenderNeedsTypedNumber() {
        listed(true, true);
        assertThat(refusal(1)).contains("Sender Traders uses e-invoicing, so the E-Way Bill must come from their "
                + "e-invoice. Enter the E-Way Bill number.");
    }

    @Test
    void eInvoiceSenderWithDeliveryChallanGoes() {
        listed(true, true);
        bill.setDocumentType(EwayBillDocumentType.DELIVERY_CHALLAN);
        assertThat(refusal(1)).isEmpty();
    }

    @Test
    void senderWhoHasNotAuthorisedNeedsTypedNumber() {
        String message = "Sender Traders has not authorised us to make E-Way Bills. Enter the E-Way Bill number.";
        when(consignors.findByGstinWithinCompany(any(), any())).thenReturn(Optional.empty());
        assertThat(refusal(1)).contains(message);
        listed(false, false);
        assertThat(refusal(1)).contains(message);
    }

    @Test
    void badDataIsRefusedWithEveryReason() {
        listed(true, false);
        bill.setConsigneePincode("1");
        assertThat(refusal(1)).contains("Receiver pincode must be 6 digits.");
    }

    @Test
    void authorisedSenderGoes() {
        listed(true, false);
        assertThat(refusal(1)).isEmpty();
    }

    @Test
    void unregisteredSenderGoes() {
        bill.setConsignorGstin(null);
        assertThat(refusal(1)).isEmpty();
        bill.setConsignorGstin("URP");
        assertThat(refusal(1)).isEmpty();
    }

    @Test
    void noAccountNeverRefuses() {
        when(resolver.hasEnabledAccount(COMPANY)).thenReturn(false);
        bill.setConsigneePincode("1");
        assertThat(refusal(5)).isEmpty();
    }
}
