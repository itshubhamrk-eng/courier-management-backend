package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.EwayBillPreflight.Problem;
import com.courier.modules.ewaybill.application.EwayBillPreflight.Result;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillDocumentType;
import com.courier.modules.ewaybill.domain.EwayBillItem;
import com.courier.shared.gst.QuantityUnit;
import com.courier.shared.gst.TransactionType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EwayBillPreflightTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 21);

    private final EwayBillPreflight preflight = new EwayBillPreflight();
    private final EwayBill bill = validBill();
    private final List<EwayBillItem> lines = new ArrayList<>(List.of(validLine()));

    static EwayBill validBill() {
        return EwayBill.builder().invoiceNumber("INV/2026-1").invoiceDate(TODAY).invoiceValue(new BigDecimal("118000"))
                .documentType(EwayBillDocumentType.INVOICE).transactionType(TransactionType.REGULAR)
                .consignorGstin("27AAPFU0939F1ZV").consignorName("Sender").consignorAddress("1 Market Yard")
                .consignorPlace("Pune").consignorPincode("411001").consignorStateCode("27")
                .consigneeGstin("29AAGCB7383J1Z4").consigneeName("Receiver").consigneeAddress("2 Main Road")
                .consigneePlace("Bengaluru").consigneePincode("560001").consigneeStateCode("29")
                .taxableValue(new BigDecimal("100000")).igstAmount(new BigDecimal("18000")).build();
    }

    static EwayBillItem validLine() {
        return EwayBillItem.builder().productName("Laptop").hsnCode("84713010").quantity(BigDecimal.ONE)
                .quantityUnit(QuantityUnit.NOS).taxableValue(new BigDecimal("100000"))
                .igstRate(new BigDecimal("18")).build();
    }

    private Result check() {
        return preflight.check(bill, lines, TODAY);
    }

    private List<String> errorFields() {
        return check().errors().stream().map(Problem::field).toList();
    }

    @Test
    void validBillPasses() {
        assertThat(check().errors()).isEmpty();
        assertThat(check().warnings()).isEmpty();
    }

    @Test
    void documentNumber() {
        bill.setInvoiceNumber("ABC/2026-27/000123");
        assertThat(errorFields()).containsExactly("documentNumber");
        bill.setDocumentNumber("ABC/2026-27/0001");
        assertThat(errorFields()).as("16 characters, and the document number wins").isEmpty();
        bill.setDocumentNumber("INV_1");
        assertThat(errorFields()).containsExactly("documentNumber");
    }

    @Test
    void documentDate() {
        bill.setInvoiceDate(TODAY.plusDays(1));
        assertThat(errorFields()).containsExactly("documentDate");
        bill.setInvoiceDate(TODAY.minusDays(180));
        assertThat(errorFields()).isEmpty();
        bill.setInvoiceDate(TODAY.minusDays(181));
        assertThat(errorFields()).containsExactly("documentDate");
    }

    @Test
    void addresses() {
        bill.setConsignorPincode("4110");
        bill.setConsigneeStateCode(null);
        assertThat(errorFields()).containsExactly("consignorPincode", "consigneeStateCode");
    }

    @Test
    void lineCount() {
        lines.clear();
        assertThat(errorFields()).containsExactly("lines");
        lines.addAll(Collections.nCopies(250, validLine()));
        assertThat(errorFields()).isEmpty();
        lines.add(validLine());
        assertThat(errorFields()).containsExactly("lines");
    }

    @Test
    void lineValues() {
        lines.get(0).setHsnCode(null);
        lines.get(0).setTaxableValue(null);
        assertThat(errorFields()).containsExactly("lines[0].hsnCode", "lines[0].taxableValue");
    }

    @Test
    void servicesAloneNeedNoBill() {
        lines.get(0).setHsnCode("996511");
        assertThat(errorFields()).containsExactly("lines");
        lines.add(validLine());
        assertThat(errorFields()).as("services beside goods are fine").isEmpty();
    }

    @Test
    void sameStateTakesCgstAndSgst() {
        bill.setConsigneeStateCode("27");
        assertThat(errorFields()).containsExactly("lines[0].igstRate");
    }

    @Test
    void differentStatesTakeIgst() {
        lines.get(0).setIgstRate(null);
        lines.get(0).setCgstRate(new BigDecimal("9"));
        assertThat(errorFields()).containsExactly("lines[0].cgstRate");
    }

    @Test
    void zeroRatesAreAllowed() {
        lines.get(0).setIgstRate(BigDecimal.ZERO);
        assertThat(errorFields()).isEmpty();
    }

    @Test
    void taxAboveInvoiceIsOnlyAWarning() {
        bill.setInvoiceValue(new BigDecimal("117998.00"));
        assertThat(check().warnings()).isEmpty();
        bill.setInvoiceValue(new BigDecimal("117997.99"));
        assertThat(check().warnings()).extracting(Problem::field).containsExactly("invoiceValue");
        assertThat(check().errors()).isEmpty();
    }

    @Test
    void otherDocumentsAndTransactionsNeedATypedNumber() {
        bill.setDocumentType(EwayBillDocumentType.CREDIT_NOTE);
        assertThat(check().summary()).contains("enter the E-Way Bill number");
        bill.setDocumentType(EwayBillDocumentType.INVOICE);
        bill.setTransactionType(TransactionType.BILL_TO_SHIP_TO);
        assertThat(errorFields()).containsExactly("transactionType");
        assertThat(check().summary()).contains("enter the E-Way Bill number");
    }

    @Test
    void allProblemsReturnedTogether() {
        bill.setInvoiceNumber("INV_1");
        bill.setConsigneePincode("0");
        lines.get(0).setHsnCode("12");
        Result result = check();
        assertThat(result.errors()).hasSize(3);
        assertThat(result.summary()).isEqualTo(String.join(" ",
                result.errors().stream().map(Problem::message).toList()));
    }
}
