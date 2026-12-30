package com.courier.modules.crossing.api;

import com.courier.modules.crossing.application.HubReceivedRow;
import com.courier.modules.crossing.application.HubReceivedTotals;
import com.courier.modules.crossing.application.HubReportService;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Hub Reports. Only "Shipments Received at Hub" needs its own endpoint; "booked at hub"
 * reuses {@code GET /shipments} and "manifests created at hub" reuses {@code GET /manifests}.
 */
@RestController
@RequestMapping("/api/v1/hub-operations/reports")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Hub Operations", description = "Hub Reports")
public class HubReportsController {

    private final HubReportService service;

    @GetMapping("/received")
    @Operation(summary = "Shipments received at a hub",
            description = "One row per receive scan at the hub, newest first. Dates are India days, both "
                    + "included, today when left out. A hub login always gets its own hub; a company admin "
                    + "names one with hubBranchId.")
    public ApiResponse<PageResponse<HubReceivedRow>> received(
            @RequestParam(required = false) UUID hubBranchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String search,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        return ApiResponse.success(PageResponse.from(service.received(hubBranchId, from, to, search, pageable)));
    }

    @GetMapping("/received/summary")
    @Operation(summary = "Totals for shipments received at a hub",
            description = "Count, boxes and weight over every row the same filters match, not one page.")
    public ApiResponse<HubReceivedTotals> receivedSummary(
            @RequestParam(required = false) UUID hubBranchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String search) {
        return ApiResponse.success(service.receivedTotals(hubBranchId, from, to, search));
    }
}
