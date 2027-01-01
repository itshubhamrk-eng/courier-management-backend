package com.courier.modules.manifest.api.dto;

import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.manifest.domain.ManifestStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Schema(name = "ManifestResponse")
public record ManifestResponse(
        UUID id, String manifestNumber, UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
        String destinationCity,
        UUID vehicleId, UUID driverUserId, String driverName, String driverMobile, ManifestStatus status,
        Instant dispatchedAt, Instant departureTime, Instant completedAt, String remarks,
        BigDecimal fuelCost, BigDecimal driverAdvance, BigDecimal tollAmount, BigDecimal otherAmount,
        Instant createdAt, Instant updatedAt, Long version,
        int shipmentCount, BigDecimal totalWeight, int totalPackages,
        BigDecimal hireCharge,
        Integer bagCount,
        @Schema(description = "Hub out-scans recorded for this manifest; set on create only")
        Integer outScannedCount,
        @Schema(description = "true for a \"Pickup to my hub\" manifest (customer to the hub)")
        boolean pickupToHub,
        @Schema(description = "Pickup to my hub only: the customer names the parcels come from, comma separated")
        String pickupFromName
) {
}
