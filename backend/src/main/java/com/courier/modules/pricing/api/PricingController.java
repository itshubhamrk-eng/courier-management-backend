package com.courier.modules.pricing.api;

import com.courier.modules.pricing.api.dto.PricingRequest;
import com.courier.modules.pricing.api.dto.PricingResponse;
import com.courier.modules.pricing.application.PricingEngine;
import com.courier.shared.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The HTTP face of the reusable {@link PricingEngine} — one endpoint, no persistence. Any
 * authenticated company user may call it (the same read tier Rate Master's calculator
 * uses): a booking clerk quoting a shipment needs this as much as an admin editing rate
 * cards does.
 */
@RestController
@RequestMapping("/api/v1/pricing")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Pricing Engine", description = "Stateless shipment charge calculation")
public class PricingController {

    private final PricingEngine pricingEngine;
    private final PricingMapper mapper;
    private final com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;
    private final com.courier.modules.customer.application.CustomerService customerService;

    @PostMapping("/calculate")
    @Operation(summary = "Calculate a shipment's charges", description = "Validates the "
            + "route, serviceability, and rate; computes volumetric and chargeable weight; "
            + "runs every enabled charge calculator; returns the full breakup. Prices "
            + "without booking — no data is persisted.")
    public ApiResponse<PricingResponse> calculate(@Valid @RequestBody PricingRequest request) {
        var command = mapper.toCommand(request);
        // A business customer's own minimum chargeable weight replaces the company default,
        // as booking does (ShipmentServiceImpl.minimumChargeableFor) — so preview == saved.
        if (request.businessCustomerId() != null) {
            var customer = customerService.getById(request.businessCustomerId());
            command = command.withMinimumChargeableWeight(
                    customer == null ? null : customer.getMinChargeableWeightKg());
        }
        var result = pricingEngine.calculate(command);
        PricingResponse response = mapper.toResponse(command, result);
        // Owner's rule 2026-12-31: a TBB shipment's price is shown to Company Admin only.
        return ApiResponse.success(tbbVisibility.hides(request.paymentModeId()) ? response.withChargesHidden() : response,
                "Price calculated");
    }
}
