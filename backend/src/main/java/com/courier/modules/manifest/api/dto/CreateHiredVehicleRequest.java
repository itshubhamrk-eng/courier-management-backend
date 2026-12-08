package com.courier.modules.manifest.api.dto;

import com.courier.modules.manifest.domain.VehicleType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateHiredVehicleRequest(
        @NotBlank @Size(max = 30) String vehicleNumber,
        @NotNull VehicleType vehicleType,
        /** Optional description, kept as the vehicle's remarks. */
        @Size(max = 500) String remarks
) {
}
