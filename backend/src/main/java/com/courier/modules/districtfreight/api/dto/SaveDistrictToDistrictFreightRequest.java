package com.courier.modules.districtfreight.api.dto;

import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

/** Body of {@code POST} and {@code PUT /api/v1/district-to-district-freight}. {@code COMPANY_ADMIN} only. */
@Schema(name = "SaveDistrictToDistrictFreightRequest",
        description = "From District + destination District or State + six weight-slab rates + ODA")
public record SaveDistrictToDistrictFreightRequest(

        @NotNull @Schema(description = "The district the freight starts from") UUID fromDistrictId,
        @Schema(description = "Destination district. Set this OR toStateId, never both.") UUID toDistrictId,
        @Schema(description = "Destination state, for a state-level rate. Set this OR toDistrictId.") UUID toStateId,

        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate1To15,
        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate16To50,
        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate51To100,
        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate101To1000,
        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate1001To1500,
        @NotNull @DecimalMin(value = "0.0", message = "cannot be negative") BigDecimal rate1501To2000,

        @Schema(description = "Defaults true.") Boolean odaApplicable,
        @DecimalMin(value = "0.0", message = "cannot be negative")
        @Schema(description = "Defaults 250.00 when omitted.") BigDecimal odaCharge,

        @Schema(description = "Defaults ACTIVE on create; unchanged on update when omitted.")
        DistrictFreightStatus status,

        @PositiveOrZero
        @Schema(description = "Required on update (a stale value returns 409); ignored on create.") Long version
) {
}
