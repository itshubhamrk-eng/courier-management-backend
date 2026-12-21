package com.courier.modules.ewaybill.api.dto;

import com.courier.modules.ewaybill.domain.EwayBillExtendReason;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(name = "ExtendEwayBillRequest", description = "Where the goods are now and why they are late")
public record ExtendEwayBillRequest(
        @NotNull EwayBillExtendReason reason,
        @NotBlank @Size(max = 50) String remarks,
        @NotBlank @Size(max = 50) String place,
        @NotBlank @Pattern(regexp = "^[1-9][0-9]{5}$", message = "must be 6 digits") String pincode,
        @Schema(description = "Kilometres still to travel") @Min(1) int remainingKm
) {
}
