package com.courier.modules.ewaybill.api;

import com.courier.modules.ewaybill.application.EwayBillMonitorService;
import com.courier.modules.ewaybill.domain.EwayBillMonitorRow;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/eway-bills/monitor")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "E-Way Bills")
public class EwayBillMonitorController {

    private final EwayBillMonitorService service;

    @GetMapping
    @Operation(summary = "E-Way Bills that need attention",
            description = "`view`: NEEDS_CORRECTION, WAITING_RETRY, EXPIRING, NO_VEHICLE, SHIPMENT_CANCELLED or ALL "
                    + "(default). A branch user sees only their own branch's bills.")
    public ApiResponse<PageResponse<EwayBillMonitorRow>> search(
            @RequestParam(required = false) String view,
            @RequestParam(required = false) UUID branchId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.success(PageResponse.from(service.search(view, branchId, page, size)));
    }

    @GetMapping("/counts")
    @Operation(summary = "How many bills each list has, and why the GSP account is blocked, if it is")
    public ApiResponse<EwayBillMonitorService.Counts> counts(@RequestParam(required = false) UUID branchId) {
        return ApiResponse.success(service.counts(branchId));
    }
}
