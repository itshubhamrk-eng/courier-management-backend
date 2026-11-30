package com.courier.modules.dashboard.api.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Daily Booking Summary: totals for the range plus one row per booking date, newest first.
 *  {@code delivered} = of those bookings, how many are delivered now; {@code deliveredInPeriod} =
 *  deliveries completed inside the range (by this branch, or company-wide), whenever booked. */
public record BookingSummaryResponse(LocalDate from, LocalDate to, long bookings, long qty, BigDecimal weight,
                                     BigDecimal amount, long delivered, long deliveredInPeriod, List<Day> days) {

    /** {@code qty} is the packages booked; {@code pending} = bookings not yet delivered. */
    public record Day(LocalDate date, long bookings, long qty, BigDecimal weight, BigDecimal amount,
                      long delivered, long pending) {
    }
}
