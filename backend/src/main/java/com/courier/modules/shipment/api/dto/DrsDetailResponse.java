package com.courier.modules.shipment.api.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DrsDetailResponse(
        UUID deliveryUserId, String deliveryPersonName, String deliveryPersonMobile, UUID deliveryBranchId, LocalDate runDate,
        String drsNumber, List<DrsShipmentRowResponse> shipments,
        UUID vendorId
) {
}
