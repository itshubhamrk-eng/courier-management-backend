package com.courier.modules.ewaybill.api;

import com.courier.modules.ewaybill.api.dto.EwayBillConsignorRequest;
import com.courier.modules.ewaybill.api.dto.EwayBillConsignorResponse;
import com.courier.modules.ewaybill.application.EwayBillConsignorService;
import com.courier.modules.ewaybill.domain.EwayBillConsignor;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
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
@RequestMapping("/api/v1/eway-bill-consignors")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "E-Way Bill Customers", description = "Customers whose E-Way Bills may be made automatically (COMPANY_ADMIN only)")
public class EwayBillConsignorController {

    private final EwayBillConsignorService service;

    @GetMapping
    @Operation(summary = "List the customers")
    public ApiResponse<List<EwayBillConsignorResponse>> list() {
        return ApiResponse.success(service.list().stream().map(EwayBillConsignorController::toResponse).toList());
    }

    @PostMapping
    @Operation(summary = "Add a customer")
    public ApiResponse<EwayBillConsignorResponse> create(@Valid @RequestBody EwayBillConsignorRequest request) {
        return ApiResponse.success(toResponse(service.create(toCommand(request))), "Customer saved");
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a customer")
    public ApiResponse<EwayBillConsignorResponse> update(@PathVariable UUID id,
                                                         @Valid @RequestBody EwayBillConsignorRequest request) {
        return ApiResponse.success(toResponse(service.update(id, toCommand(request))), "Customer saved");
    }

    private static EwayBillConsignorService.Command toCommand(EwayBillConsignorRequest r) {
        return new EwayBillConsignorService.Command(r.gstin(), r.name(), r.authorised(), r.authorisedOn(),
                r.authorisedNote(), r.eInvoiceEnabled());
    }

    private static EwayBillConsignorResponse toResponse(EwayBillConsignor c) {
        return new EwayBillConsignorResponse(c.getId(), c.getGstin(), c.getName(), c.isAuthorised(),
                c.getAuthorisedOn(), c.getAuthorisedNote(), c.isEInvoiceEnabled(), c.getUpdatedAt());
    }
}
