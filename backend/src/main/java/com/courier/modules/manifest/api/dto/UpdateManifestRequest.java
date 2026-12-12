package com.courier.modules.manifest.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Schema(name = "UpdateManifestRequest")
public record UpdateManifestRequest(
        @NotNull @Schema(description = "The branch, hub or vendor it goes to") UUID deliveryBranchId,
        @NotEmpty @Schema(description = "Every shipment the manifest should carry after the edit")
        List<@NotNull UUID> shipmentIds,
        @Size(max = 120) String driverName,
        @Size(max = 20) String driverMobile,
        UUID vehicleId,
        @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal hireCharge,
        @NotNull Long version,
        @Min(0) @Max(9999) @Schema(description = "Bags it travels in; left out keeps the saved count") Integer bagCount
) {
}
