package com.courier.modules.shipment.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One line of the Rate Not Setup report: a TBB shipment booked without a customer rate that
 * still waits for one. Dates are India days.
 *
 * @param customerName      the TBB customer's display name, else the sender's name
 * @param fromBranch        the booking branch's name
 * @param fromDistrict      the district the pickup pincode resolves to; null when unresolved
 * @param toDistrict        the district the delivery pincode (and picked area) resolves to
 * @param pieces            number of packages
 * @param bookingBranchName the booking branch's name
 * @param rateNotSetSince   when the shipment was flagged; null for rows flagged before this was kept
 * @param daysPending       whole India days from {@code rateNotSetSince} (else the booking date) to today
 */
public record RateNotSetupRow(
        UUID shipmentId,
        LocalDate bookingDate,
        String awbNo,
        String customerName,
        String fromBranch,
        String fromDistrict,
        String toDistrict,
        String toPincode,
        Integer pieces,
        BigDecimal chargeableWeight,
        String bookingBranchName,
        Instant rateNotSetSince,
        Long daysPending
) {
}
