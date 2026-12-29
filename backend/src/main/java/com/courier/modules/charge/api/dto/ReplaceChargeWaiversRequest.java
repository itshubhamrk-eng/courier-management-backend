package com.courier.modules.charge.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/** Body of {@code PUT /api/v1/charges/waivers}: the branch's whole waived set. */
@Schema(name = "ReplaceChargeWaiversRequest", description = "Charges not applied to a branch's bookings")
public record ReplaceChargeWaiversRequest(

        @NotNull @Schema(description = "Empty clears every waiver") List<@NotNull UUID> chargeIds
) {
}
