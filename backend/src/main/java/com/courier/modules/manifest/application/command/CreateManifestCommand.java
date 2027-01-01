package com.courier.modules.manifest.application.command;

import com.courier.modules.manifest.domain.DeliveryMode;
import com.courier.modules.shipment.domain.FlowType;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * {@code bookingBranchId}/{@code deliveryBranchId} are asserted against, not trusted
 * blindly — every shipment id supplied must already carry exactly these two branches
 * (see {@code ManifestServiceImpl.create}), so a manifest can never end up grouping
 * shipments travelling different lanes. {@code deliveryBranchId} is required for
 * {@link DeliveryMode#BRANCH_DELIVERY} and must be absent for
 * {@link DeliveryMode#DIRECT_COMPANY_DELIVERY} — validated in
 * {@code ManifestServiceImpl.create}, not here. {@code deliveryMode} null defaults to
 * {@code BRANCH_DELIVERY}. {@code hubTransfer} marks a Manifest Creation whose {@code deliveryBranchId}
 * is a HUB (a stop en route, not the final delivery branch): shipments get only their
 * next stop set, and the hub assigns the real delivery branch from its own Manifest Creation.
 * {@code flowType} {@link FlowType#MSRTC} marks a branch-to-branch MSRTC manifest.
 * Driver, vehicle and hire charge are optional: a hub names them here, other branches at dispatch.
 * {@code pickupToHub} marks a "Pickup to my hub" manifest: a hub's own customer-booked parcels
 * travelling from the customer to that same hub, dispatched the moment it is created.
 */
public record CreateManifestCommand(
        UUID bookingBranchId,
        UUID deliveryBranchId,
        DeliveryMode deliveryMode,
        String destinationCity,
        List<UUID> shipmentIds,
        String remarks,
        boolean hubTransfer,
        FlowType flowType,
        String driverName,
        String driverMobile,
        UUID vehicleId,
        BigDecimal hireCharge,
        List<UUID> outScannedShipmentIds,
        boolean pickupToHub
) {
    public CreateManifestCommand(UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
                                 String destinationCity, List<UUID> shipmentIds, String remarks,
                                 boolean hubTransfer, FlowType flowType, String driverName,
                                 String driverMobile, UUID vehicleId, BigDecimal hireCharge,
                                 List<UUID> outScannedShipmentIds) {
        this(bookingBranchId, deliveryBranchId, deliveryMode, destinationCity, shipmentIds, remarks, hubTransfer,
                flowType, driverName, driverMobile, vehicleId, hireCharge, outScannedShipmentIds, false);
    }

    public CreateManifestCommand(UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
                                 String destinationCity, List<UUID> shipmentIds, String remarks,
                                 boolean hubTransfer, FlowType flowType, String driverName,
                                 String driverMobile, UUID vehicleId, BigDecimal hireCharge) {
        this(bookingBranchId, deliveryBranchId, deliveryMode, destinationCity, shipmentIds, remarks, hubTransfer,
                flowType, driverName, driverMobile, vehicleId, hireCharge, null);
    }

    public CreateManifestCommand(UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
                                 String destinationCity, List<UUID> shipmentIds, String remarks,
                                 boolean hubTransfer, FlowType flowType) {
        this(bookingBranchId, deliveryBranchId, deliveryMode, destinationCity, shipmentIds, remarks, hubTransfer,
                flowType, null, null, null, null);
    }

    public CreateManifestCommand(UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
                                 String destinationCity, List<UUID> shipmentIds, String remarks) {
        this(bookingBranchId, deliveryBranchId, deliveryMode, destinationCity, shipmentIds, remarks, false,
                FlowType.STANDARD);
    }

    public CreateManifestCommand(UUID bookingBranchId, UUID deliveryBranchId, DeliveryMode deliveryMode,
                                 String destinationCity, List<UUID> shipmentIds, String remarks,
                                 boolean hubTransfer) {
        this(bookingBranchId, deliveryBranchId, deliveryMode, destinationCity, shipmentIds, remarks, hubTransfer,
                FlowType.STANDARD);
    }
}
