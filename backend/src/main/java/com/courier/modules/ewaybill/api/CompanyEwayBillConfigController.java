package com.courier.modules.ewaybill.api;

import com.courier.modules.ewaybill.api.dto.CompanyEwayBillConfigRequest;
import com.courier.modules.ewaybill.api.dto.CompanyEwayBillConfigResponse;
import com.courier.modules.ewaybill.application.CompanyEwayBillConfigService;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/company-ewaybill-config")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Company E-Way Bill Config", description = "Per-company, per-GSTIN E-Way Bill GSP accounts (COMPANY_ADMIN only)")
public class CompanyEwayBillConfigController {

    private final CompanyEwayBillConfigService service;

    @GetMapping
    @Operation(summary = "List the company's E-Way Bill GSP accounts",
            description = "Never returns a password or client secret, only whether each is set.")
    public ApiResponse<List<CompanyEwayBillConfigResponse>> list() {
        return ApiResponse.success(service.list().stream().map(CompanyEwayBillConfigController::toResponse).toList());
    }

    @PostMapping
    @Operation(summary = "Add an E-Way Bill GSP account for one GSTIN")
    public ApiResponse<CompanyEwayBillConfigResponse> create(@Valid @RequestBody CompanyEwayBillConfigRequest request) {
        return ApiResponse.success(toResponse(service.create(toCommand(request))), "E-Way Bill settings saved");
    }

    @PostMapping("/{id}/test")
    @Operation(summary = "Log in to the GSP with a saved account",
            description = "Makes no E-Way Bill. A login that works lifts the block on a refused account.")
    public ApiResponse<ConnectionTest> test(@PathVariable UUID id) {
        var result = service.testConnection(id);
        return ApiResponse.success(new ConnectionTest(result.ok(), result.message()));
    }

    @Schema(name = "EwayBillConnectionTest")
    public record ConnectionTest(boolean ok, String message) {
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update an E-Way Bill GSP account",
            description = "A blank password or client secret keeps the stored one.")
    public ApiResponse<CompanyEwayBillConfigResponse> update(@PathVariable UUID id,
                                                             @Valid @RequestBody CompanyEwayBillConfigRequest request) {
        return ApiResponse.success(toResponse(service.update(id, toCommand(request))), "E-Way Bill settings saved");
    }

    private static CompanyEwayBillConfigService.Command toCommand(CompanyEwayBillConfigRequest r) {
        return new CompanyEwayBillConfigService.Command(r.gstin(), r.enabled(), r.mode(), r.gspProvider(),
                r.transporterId(), r.apiUsername(), r.apiPassword(), r.clientId(), r.clientSecret(), r.remarks());
    }

    private static CompanyEwayBillConfigResponse toResponse(CompanyEwayBillConfig c) {
        return new CompanyEwayBillConfigResponse(c.getId(), c.getGstin(), c.isEnabled(), c.getMode(),
                c.getGspProvider(), c.getTransporterId(), c.getApiUsername(), c.hasApiPassword(),
                c.getClientId(), c.hasClientSecret(), c.getRemarks(),
                c.getBlockedAt(), c.getBlockedReason(), c.getUpdatedAt(), c.getVersion());
    }
}
