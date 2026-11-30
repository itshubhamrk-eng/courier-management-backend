package com.courier.modules.dashboard.api;

import com.courier.modules.dashboard.api.dto.BookingSummaryResponse;
import com.courier.modules.dashboard.api.dto.DashboardSummaryResponse;
import com.courier.modules.dashboard.application.BookingSummaryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.RequestParam;
import java.time.LocalDate;
import com.courier.modules.dashboard.application.DashboardService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The operational dashboard's single summary endpoint. Any authenticated user may call
 * it (see {@code SecurityConfig}'s default {@code anyRequest().authenticated()}) — the
 * figures are scoped to the caller's company by the standard Hibernate filter, the same
 * as every other company-owned read.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Dashboard")
public class DashboardController {

    private final DashboardService service;
    private final BookingSummaryService bookingSummaryService;

    @GetMapping("/summary")
    @Operation(summary = "Operational dashboard summary",
            description = "Shipment-derived counts, revenue, recent shipments and a merged "
                    + "recent-activity feed (bookings/deliveries/wallet moves) for the "
                    + "caller's company. Branch/hub/company counts are not included here — "
                    + "the frontend already derives those from the live list endpoints. A "
                    + "caller with no own branch (COMPANY_ADMIN) additionally receives "
                    + "companyOverview: the shipment pipeline, action-required backlog "
                    + "counts, company-wide wallet total and top branches/customers.")
    public ApiResponse<DashboardSummaryResponse> summary() {
        return ApiResponse.success(service.summary());
    }

    @GetMapping("/booking-summary")
    @Operation(summary = "Daily booking summary",
            description = "Per booking date: bookings, qty (packages), weight, amount and delivered, for the "
                    + "caller's own booking branch (company-wide for a caller with no branch). Defaults to the "
                    + "current month.")
    public ApiResponse<BookingSummaryResponse> bookingSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(bookingSummaryService.summary(from, to));
    }
}
