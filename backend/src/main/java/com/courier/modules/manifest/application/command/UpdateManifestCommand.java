package com.courier.modules.manifest.application.command;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The whole editable state of a manifest that has not left yet: {@code shipmentIds} is the full
 *  list it should carry afterwards, not a difference. */
public record UpdateManifestCommand(
        UUID deliveryBranchId,
        List<UUID> shipmentIds,
        String driverName,
        String driverMobile,
        UUID vehicleId,
        BigDecimal hireCharge,
        Long expectedVersion,
        /** Null keeps the saved count. */
        Integer bagCount
) {
    public UpdateManifestCommand(UUID deliveryBranchId, List<UUID> shipmentIds, String driverName, String driverMobile,
                                 UUID vehicleId, BigDecimal hireCharge, Long expectedVersion) {
        this(deliveryBranchId, shipmentIds, driverName, driverMobile, vehicleId, hireCharge, expectedVersion, null);
    }
}
