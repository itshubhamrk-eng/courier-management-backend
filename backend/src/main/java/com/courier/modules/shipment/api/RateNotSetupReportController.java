package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.RateNotSetupReportService;
import com.courier.modules.shipment.domain.RateNotSetupRow;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports/rate-not-setup")
@RequiredArgsConstructor
@Tag(name = "Reports")
@SecurityRequirement(name = "bearerAuth")
public class RateNotSetupReportController {

    /** Same per-request cap as the MIS Report; the web asks page by page for an export. */
    private static final int MAX_PAGE_SIZE = 100;

    private final RateNotSetupReportService service;

    @GetMapping
    @Operation(summary = "Rate Not Setup report",
            description = "TBB shipments booked between `bookedFrom` and `bookedTo` (both required, at most "
                    + "366 days) without a customer rate and still waiting for one, cancelled ones left out, "
                    + "oldest booking first. Optional `businessCustomerId` (that customer and its child "
                    + "customers) and `branchId` (booking branch; a branch user always gets their own). "
                    + "`daysPending`: whole India days from `rateNotSetSince` (the booking date when that is "
                    + "empty) to today. `size` capped at 100.")
    public ApiResponse<PageResponse<RateNotSetupRow>> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bookedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bookedTo,
            @RequestParam(required = false) UUID businessCustomerId,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return ApiResponse.success(PageResponse.from(
                service.search(bookedFrom, bookedTo, businessCustomerId, branchId, pageable)));
    }
}
