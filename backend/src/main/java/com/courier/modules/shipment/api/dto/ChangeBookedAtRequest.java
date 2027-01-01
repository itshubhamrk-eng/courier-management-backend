package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.domain.BookedAt;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Change only "Booked at" of a booked shipment; {@code version} optional (stale = 409). */
public record ChangeBookedAtRequest(
        @NotNull @Schema(description = "HUB or CUSTOMER") BookedAt bookedAt,
        Long version
) {
}
