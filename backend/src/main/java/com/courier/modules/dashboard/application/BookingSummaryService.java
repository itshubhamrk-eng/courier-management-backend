package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.BookingSummaryResponse;

import java.time.LocalDate;

public interface BookingSummaryService {

    /**
     * Daily booking summary for the caller's own booking branch, or company-wide for a caller
     * with no own branch. Defaults to the current month when {@code from}/{@code to} are null.
     */
    BookingSummaryResponse summary(LocalDate from, LocalDate to);
}
