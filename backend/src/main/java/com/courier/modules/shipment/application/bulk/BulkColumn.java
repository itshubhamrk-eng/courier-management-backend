package com.courier.modules.shipment.application.bulk;

import java.util.Arrays;
import java.util.List;

/**
 * The columns of a Bulk Booking file, in template order. Sender columns belong to cash
 * files only: in a TBB file the picked customer is the sender of every row.
 */
public enum BulkColumn {
    SENDER_NAME("senderName", "Sender Name", true, true),
    SENDER_PHONE("senderPhone", "Sender Phone", true, true),
    SENDER_ADDRESS("senderAddress", "Sender Address", true, true),
    SENDER_PINCODE("senderPincode", "Sender Pincode", true, true),
    SHIPMENT_NO("shipmentNo", "Shipment No", false, false),
    RECEIVER_NAME("receiverName", "Receiver Name", true, false),
    RECEIVER_PHONE("receiverPhone", "Receiver Phone", true, false),
    RECEIVER_ADDRESS("receiverAddress", "Receiver Address", true, false),
    RECEIVER_PINCODE("receiverPincode", "Receiver Pincode", true, false),
    RECEIVER_AREA("receiverArea", "Receiver Area", false, false),
    SERVICE_TYPE("serviceType", "Service Type", true, false),
    TYPE("type", "Type", false, false),
    PIECES("pieces", "Pieces", true, false),
    WEIGHT_KG("weightKg", "Weight (kg)", true, false),
    INVOICE_NO("invoiceNo", "Invoice No", false, false),
    INVOICE_DATE("invoiceDate", "Invoice Date", false, false),
    INVOICE_VALUE("invoiceValue", "Invoice Value", true, false),
    /** One per Invoice No, comma separated in the same order; needed for an invoice over the E-Way Bill limit. */
    EWAY_BILL_NO("ewayBillNo", "E-Way Bill No", false, false),
    SENDER_GSTIN("senderGstin", "Sender GSTIN", false, false),
    RECEIVER_GSTIN("receiverGstin", "Receiver GSTIN", false, false),
    HSN_CODE("hsnCode", "HSN Code", false, false),
    REMARKS("remarks", "Remarks", false, false);

    private final String key;
    private final String header;
    private final boolean required;
    private final boolean cashOnly;

    BulkColumn(String key, String header, boolean required, boolean cashOnly) {
        this.key = key;
        this.header = header;
        this.required = required;
        this.cashOnly = cashOnly;
    }

    public String key() {
        return key;
    }

    public String header() {
        return header;
    }

    public boolean inMode(BulkMode mode) {
        return !cashOnly || mode == BulkMode.CASH;
    }

    public boolean required(BulkMode mode) {
        return required && inMode(mode);
    }

    /** The columns a file of this mode has, in template order. */
    public static List<BulkColumn> forMode(BulkMode mode) {
        return Arrays.stream(values()).filter(c -> c.inMode(mode)).toList();
    }

    /** Header text with case, spaces and punctuation ignored, so " receiver name " matches. */
    static String normalise(String header) {
        return header == null ? "" : header.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
