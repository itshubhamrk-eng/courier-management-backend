package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillDocumentType;
import com.courier.modules.ewaybill.domain.EwayBillItem;
import com.courier.shared.gst.Gstin;
import com.courier.shared.gst.TransactionType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What the government system would refuse a Part-A for, found before sending it, every problem
 * at once and in words staff can act on. Tax rates are not checked against a list: the
 * published one may lag a rate change, so the government system decides those.
 */
@Component
public class EwayBillPreflight {

    static final int MAX_LINES = 250;
    static final int MAX_AGE_DAYS = 180;
    private static final BigDecimal GRACE = new BigDecimal("2.00");
    private static final Pattern DOCUMENT_NUMBER = Pattern.compile("^[A-Za-z0-9/-]{1,16}$");
    private static final Pattern PINCODE = Pattern.compile("^[1-9][0-9]{5}$");
    private static final Pattern STATE = Pattern.compile("^[0-9]{2}$");
    private static final Pattern HSN = Pattern.compile("^([0-9]{4}|[0-9]{6}|[0-9]{8})$");
    private static final String TYPE_IT = " Make it on the portal and enter the E-Way Bill number.";

    /** @param field the bill's field, e.g. {@code consignorPincode} or {@code lines[0].hsnCode} */
    public record Problem(String field, String message) {
    }

    public record Result(List<Problem> errors, List<Problem> warnings) {
        public String summary() {
            return errors.stream().map(Problem::message).collect(Collectors.joining(" "));
        }

        public boolean ok() {
            return errors.isEmpty();
        }
    }

    public Result check(EwayBill bill, List<EwayBillItem> lines, LocalDate today) {
        List<Problem> errors = new ArrayList<>();
        document(bill, today, errors);
        party("consignor", "Sender", bill.getConsignorGstin(), bill.getConsignorPincode(),
                bill.getConsignorStateCode(), errors);
        party("consignee", "Receiver", bill.getConsigneeGstin(), bill.getConsigneePincode(),
                bill.getConsigneeStateCode(), errors);
        lines(bill, lines, errors);
        return new Result(List.copyOf(errors), warnings(bill));
    }

    private static void document(EwayBill bill, LocalDate today, List<Problem> errors) {
        if (bill.getDocumentType() == EwayBillDocumentType.CREDIT_NOTE) {
            errors.add(new Problem("documentType", "A credit note cannot be sent automatically." + TYPE_IT));
        }
        if (bill.getTransactionType() != null && bill.getTransactionType() != TransactionType.REGULAR) {
            errors.add(new Problem("transactionType",
                    "Only regular (same bill-to and ship-to) movements can be sent automatically." + TYPE_IT));
        }
        String number = isBlank(bill.getDocumentNumber()) ? bill.getInvoiceNumber() : bill.getDocumentNumber();
        if (number == null || !DOCUMENT_NUMBER.matcher(number).matches()) {
            errors.add(new Problem("documentNumber", "Document number " + (number == null ? "" : number)
                    + " must be 1 to 16 letters, digits, - or /."));
        }
        LocalDate date = bill.getDocumentDate() != null ? bill.getDocumentDate() : bill.getInvoiceDate();
        if (date == null || date.isAfter(today)) {
            errors.add(new Problem("documentDate", "Document date cannot be missing or in the future."));
        } else if (date.isBefore(today.minusDays(MAX_AGE_DAYS))) {
            errors.add(new Problem("documentDate", "Document date is more than " + MAX_AGE_DAYS + " days old."));
        }
    }

    private static void party(String field, String who, String gstin, String pincode, String state,
                              List<Problem> errors) {
        if (!isBlank(gstin) && !Gstin.isUnregistered(gstin) && !Gstin.isValid(gstin)) {
            errors.add(new Problem(field + "Gstin", who + " GSTIN " + gstin + " is not valid."));
        }
        if (pincode == null || !PINCODE.matcher(pincode.trim()).matches()) {
            errors.add(new Problem(field + "Pincode", who + " pincode must be 6 digits."));
        }
        if (state == null || !STATE.matcher(state).matches()) {
            errors.add(new Problem(field + "StateCode", who + " state is missing."));
        }
    }

    private static void lines(EwayBill bill, List<EwayBillItem> lines, List<Problem> errors) {
        if (lines.isEmpty()) {
            errors.add(new Problem("lines", "At least one goods line is needed."));
            return;
        }
        if (lines.size() > MAX_LINES) {
            errors.add(new Problem("lines", "An E-Way Bill takes at most " + MAX_LINES + " goods lines."));
        }
        if (lines.stream().allMatch(l -> l.getHsnCode() != null && l.getHsnCode().startsWith("99"))) {
            errors.add(new Problem("lines", "Every line is a service (HSN 99...). An E-Way Bill needs goods."));
        }
        boolean statesKnown = bill.getConsignorStateCode() != null && bill.getConsigneeStateCode() != null;
        boolean sameState = statesKnown && bill.getConsignorStateCode().equals(bill.getConsigneeStateCode());
        for (int i = 0; i < lines.size(); i++) {
            EwayBillItem line = lines.get(i);
            String at = "lines[" + i + "].";
            String label = "Line " + (i + 1) + ": ";
            if (line.getHsnCode() == null || !HSN.matcher(line.getHsnCode()).matches()) {
                errors.add(new Problem(at + "hsnCode", label + "HSN code must be 4, 6 or 8 digits."));
            }
            if (line.getTaxableValue() == null || line.getTaxableValue().signum() < 0) {
                errors.add(new Problem(at + "taxableValue", label + "taxable value is missing."));
            }
            if (sameState && charged(line.getIgstRate())) {
                errors.add(new Problem(at + "igstRate", label + "within one state use CGST and SGST, not IGST."));
            }
            if (statesKnown && !sameState && (charged(line.getCgstRate()) || charged(line.getSgstRate()))) {
                errors.add(new Problem(at + (charged(line.getCgstRate()) ? "cgstRate" : "sgstRate"),
                        label + "between two states use IGST, not CGST and SGST."));
            }
        }
    }

    /** Only a warning: the government system relaxes this for some goods. */
    private static List<Problem> warnings(EwayBill bill) {
        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal part : new BigDecimal[]{bill.getTaxableValue(), bill.getCgstAmount(), bill.getSgstAmount(),
                bill.getIgstAmount(), bill.getCessAmount()}) {
            if (part != null) total = total.add(part);
        }
        boolean above = bill.getInvoiceValue() != null
                && total.subtract(bill.getInvoiceValue()).compareTo(GRACE) > 0;
        return above ? List.of(new Problem("invoiceValue", "Taxable value plus tax (" + total.setScale(2,
                java.math.RoundingMode.HALF_UP).toPlainString() + ") is more than the invoice value.")) : List.of();
    }

    private static boolean charged(BigDecimal rate) {
        return rate != null && rate.signum() > 0;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
