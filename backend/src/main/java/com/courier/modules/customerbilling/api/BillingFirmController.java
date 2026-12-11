package com.courier.modules.customerbilling.api;

import com.courier.modules.customerbilling.api.CustomerBillingDtos.BillingFirmRequest;
import com.courier.modules.customerbilling.api.CustomerBillingDtos.BillingFirmResponse;
import com.courier.modules.customerbilling.application.BillingFirmService;
import com.courier.modules.customerbilling.domain.BillingFirm;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Extra legal firms (own name and GSTIN) TBB invoices can be issued under. */
@RestController
@RequestMapping("/api/v1/billing-firms")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Customer Billing", description = "TBB customer invoices and receipts")
public class BillingFirmController {

    private final BillingFirmService service;

    @GetMapping
    @Operation(summary = "List billing firms", description = "Active first. The Company Profile is the default firm and is not listed.")
    public ApiResponse<List<BillingFirmResponse>> list() {
        return ApiResponse.success(service.list().stream().map(BillingFirmController::toResponse).toList());
    }

    @PostMapping
    @Operation(summary = "Add a billing firm", description = "Company admin only. Invoice prefix: 2-6 letters/digits, unique, not BI.")
    public ResponseEntity<ApiResponse<BillingFirmResponse>> create(@Valid @RequestBody BillingFirmRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(toResponse(service.create(input(r))), "Billing firm added"));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Edit a billing firm", description = "Company admin only. Set active=false to stop offering it; its invoices keep their firm.")
    public ApiResponse<BillingFirmResponse> update(@PathVariable UUID id, @Valid @RequestBody BillingFirmRequest r) {
        return ApiResponse.success(toResponse(service.update(id, input(r))), "Billing firm saved");
    }

    private static BillingFirmService.FirmInput input(BillingFirmRequest r) {
        return new BillingFirmService.FirmInput(r.firmName(), r.gstNumber(), r.address(), r.mobile(), r.email(),
                r.invoicePrefix(), r.active());
    }

    private static BillingFirmResponse toResponse(BillingFirm f) {
        return new BillingFirmResponse(f.getId(), f.getFirmName(), f.getGstNumber(), f.getAddress(), f.getMobile(),
                f.getEmail(), f.getInvoicePrefix(), f.isActive(), f.getVersion());
    }
}
