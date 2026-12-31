package com.courier.modules.shipment.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One shipment line of the MIS Report, in the owner's Excel column order. Dates are India days;
 * the screen and the Excel file format them.
 *
 * @param origin           booking branch city (its name when the city is blank)
 * @param location         delivery city (the delivery branch's city when the shipment has none)
 * @param manifestLocation where the last manifest the shipment travelled on was going (branch,
 *                         hub or vendor name); null if it was never manifested
 * @param invoiceValue     the invoice value, or the declared value when no invoice value was given
 * @param tat              whole days from booking to delivery; null until delivered
 * @param pod              where its proof of delivery can be seen; null when there is none
 */
public record MisReportRow(
        UUID shipmentId,
        LocalDate bookingDate,
        String awbNo,
        String consignorName,
        String origin,
        String consigneeName,
        String location,
        String manifestLocation,
        Integer qty,
        BigDecimal actualWeight,
        BigDecimal chargeableWeight,
        String invoiceNo,
        BigDecimal invoiceValue,
        Long tat,
        LocalDate deliveryDate,
        LocalDate edd,
        ShipmentStatus status,
        PodSource pod
) {
    /** {@code PHOTO}: a delivery photo or signature, shown on the shipment page.
     *  {@code DOCUMENT}: a POD file uploaded on the shipment's documents page. */
    public enum PodSource { PHOTO, DOCUMENT }
}
