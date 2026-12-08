package com.courier.modules.dashboard.api;

import com.courier.modules.dashboard.api.dto.OperationsStageDetailResponse;
import com.courier.modules.dashboard.api.dto.OperationsSummaryResponse;
import com.courier.modules.dashboard.application.OperationsDashboardService;
import com.courier.modules.dashboard.application.OperationsStage;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dashboard/operations")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Operations Dashboard")
@PreAuthorize("hasRole('COMPANY_ADMIN')")
public class OperationsDashboardController {

    private final OperationsDashboardService service;

    @GetMapping
    @Operation(summary = "Operations dashboard counts",
            description = "All-time count per pipeline status (booked, ready for manifest, pending manifest "
                    + "finalization / in-scan, in scan, out for delivery, pending POD upload) and the "
                    + "same counts per branch. Optional branchId (the branch the shipment is currently at) and "
                    + "booking-date from/to filters.")
    public ApiResponse<OperationsSummaryResponse> summary(
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(service.summary(branchId, from, to));
    }

    @GetMapping("/{stage}/shipments")
    @Operation(summary = "LR cards of one stage, grouped by branch")
    public ApiResponse<OperationsStageDetailResponse> detail(
            @PathVariable OperationsStage stage,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean all) {
        return ApiResponse.success(all ? service.detail(stage, branchId, from, to, true)
                : service.detail(stage, branchId, from, to));
    }
}
