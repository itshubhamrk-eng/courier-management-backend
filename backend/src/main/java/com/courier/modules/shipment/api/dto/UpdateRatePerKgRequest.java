package com.courier.modules.shipment.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** Admin charge edit: a new Rate/KG and/or a new actual weight (kg); null keeps the booked value. */
public record UpdateRatePerKgRequest(
        @NotNull Long version,
        @DecimalMin(value = "0.0", inclusive = false, message = "must be greater than zero")
        BigDecimal ratePerKg,
        @DecimalMin(value = "0.0", inclusive = false, message = "must be greater than zero")
        BigDecimal actualWeight
) {
}
