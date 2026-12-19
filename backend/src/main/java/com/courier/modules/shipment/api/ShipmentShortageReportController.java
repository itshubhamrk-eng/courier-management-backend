package com.courier.modules.shipment.api;

import com.courier.modules.shipment.application.ShipmentShortageReportService;
import com.courier.modules.shipment.domain.ShortageReportRow;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports/short-shipments")
@RequiredArgsConstructor
@Tag(name = "Reports")
@SecurityRequirement(name = "bearerAuth")
public class ShipmentShortageReportController {

    private final ShipmentShortageReportService service;

    @GetMapping
    @Operation(summary = "Short Shipment Report",
            description = "Shipments left short at an In Scan (not every package scanned, or reported missing), "
                    + "newest first. `status`: ALL (default), OPEN (not received yet) or RECEIVED. Dates are "
                    + "India days on the report time. A branch user sees only their own branch's shortages.")
    public ApiResponse<PageResponse<ShortageReportRow>> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) UUID parentCustomerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 5000),
                Sort.by(Sort.Direction.DESC, "reportedAt"));
        return ApiResponse.success(PageResponse.from(service.search(from, to, status, branchId, parentCustomerId, pageable)));
    }
}
