package com.courier.modules.shipment.api.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DrsDetailResponse(
        UUID deliveryUserId, String deliveryPersonName, String deliveryPersonMobile, UUID deliveryBranchId, LocalDate runDate,
        String drsNumber, List<DrsShipmentRowResponse> shipments,
        UUID vendorId,
        java.math.BigDecimal hireCharge,
        /** Vehicles used on the run: normally one, more when the driver's day spans several DRSs. */
        List<UUID> vehicleIds
) {
}
