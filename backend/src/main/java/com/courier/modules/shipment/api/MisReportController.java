package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.MisReportService;
import com.courier.modules.shipment.domain.MisReportRow;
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
@RequestMapping("/api/v1/reports/mis")
@RequiredArgsConstructor
@Tag(name = "Reports")
@SecurityRequirement(name = "bearerAuth")
public class MisReportController {

    /** Same per-request cap as the shipment list; the web asks page by page for an export. */
    private static final int MAX_PAGE_SIZE = 100;

    private final MisReportService service;

    @GetMapping
    @Operation(summary = "MIS Report",
            description = "One line per shipment booked between `bookedFrom` and `bookedTo` (both required, "
                    + "at most 366 days), cancelled ones left out, oldest booking first. Optional "
                    + "`businessCustomerId` (that customer and its child customers) and `branchId` (booking "
                    + "branch; a branch user always gets their own). Manifest Location is the destination of "
                    + "the last manifest the shipment travelled on. `pod`: PHOTO (delivery photo/signature on "
                    + "the shipment page), DOCUMENT (an uploaded POD document) or null. `size` capped at 100.")
    public ApiResponse<PageResponse<MisReportRow>> search(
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
