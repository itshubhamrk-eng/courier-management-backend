package com.courier.modules.charge.api;

import com.courier.modules.charge.api.dto.ReplaceChargeWaiversRequest;
import com.courier.modules.charge.application.ChargeWaiverService;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The charges one branch does not pay — see {@link ChargeWaiverService}. */
@RestController
@RequestMapping("/api/v1/charges/waivers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Charges")
public class ChargeWaiverController {

    private final ChargeWaiverService service;

    @GetMapping
    @Operation(summary = "List a branch's waived charges",
            description = "`COMPANY_ADMIN` or `CHARGE_READ`.")
    public ApiResponse<List<ChargeWaiverService.View>> list(@RequestParam UUID branchId) {
        return ApiResponse.success(service.list(branchId));
    }

    @PutMapping
    @Operation(summary = "Replace a branch's waived charges",
            description = "`COMPANY_ADMIN`. The listed charges are left off bookings made at the "
                    + "branch; an empty list means every charge applies.")
    public ApiResponse<List<ChargeWaiverService.View>> replace(
            @RequestParam UUID branchId, @Valid @RequestBody ReplaceChargeWaiversRequest request) {
        return ApiResponse.success(service.replace(branchId, request.chargeIds()), "Charge waivers saved");
    }
}
