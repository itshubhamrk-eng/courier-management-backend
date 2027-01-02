package com.courier.modules.shipment.application.command;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * GST data a booking carries for E-Way Bills: the consignor's invoices and both parties'
 * GST identity. Every part optional; {@code null} as a whole means "none given", which on
 * an edit keeps what the shipment already has.
 *
 * @param invoices  one per consignor invoice; empty falls back to the E-Way Bill block's
 *                  single invoice, if any (see {@code ShipmentServiceImpl})
 * @param consignor sender's GST identity
 * @param consignee receiver's GST identity
 */
public record ShipmentGstCommand(List<Invoice> invoices, Party consignor, Party consignee) {

    /**
     * @param documentType   name of {@code EwayBillDocumentType}; null means INVOICE
     * @param ewayBillNumber this invoice's own E-Way Bill No, 12 or 14 digits; required when its
     *                       value is over the company's E-Way Bill limit. Null on an edit keeps
     *                       the stored one.
     */
    public record Invoice(String invoiceNumber, LocalDate invoiceDate, BigDecimal invoiceValue, String documentType,
                          String ewayBillNumber) {

        public Invoice(String invoiceNumber, LocalDate invoiceDate, BigDecimal invoiceValue, String documentType) {
            this(invoiceNumber, invoiceDate, invoiceValue, documentType, null);
        }
    }

    /**
     * @param gstin     15-character GSTIN, or blank / {@code URP} for an unregistered party
     * @param tradeName legal / trade name where it differs from the shipment's party name
     * @param place     town or city
     */
    public record Party(String gstin, String tradeName, String place) {
    }
}
