package com.courier.modules.dashboard.application;

import com.courier.modules.shipment.domain.ShipmentRepository.OperationsRow;
import com.courier.modules.shipment.domain.ShipmentStatus;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * The Operations Dashboard's pipeline stages. Each owns the shipment statuses it counts and
 * the rule for which branch is waiting to act on a shipment at that stage (falling back along
 * the chain when a branch column is still null — the delivery branch is assigned late).
 */
public enum OperationsStage {

    /** Booked, not yet on a manifest creation. */
    BOOKED("Booked", EnumSet.of(ShipmentStatus.BOOKED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return r.getBookingBranchId();
        }
    },
    /** Waiting for its manifest creation, e.g. hub-direct or returned from a cancelled manifest. */
    READY_FOR_MANIFEST("Ready for Manifest", EnumSet.of(ShipmentStatus.READY_FOR_MANIFEST)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return r.getBookingBranchId();
        }
    },
    PENDING_MANIFEST_FINALIZATION("Pending Manifest Finalization", EnumSet.of(ShipmentStatus.MANIFEST_CREATED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return r.getBookingBranchId();
        }
    },
    PENDING_MANIFEST_INSCAN("Pending Manifest In-Scan", EnumSet.of(ShipmentStatus.DISPATCHED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return first(r.getDeliveryBranchId(), r.getNextLocationId(), r.getBookingBranchId());
        }
    },
    IN_SCAN("In Scan (Pending Delivery)", EnumSet.of(ShipmentStatus.IN_SCAN)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return first(r.getCurrentLocationId(), r.getDeliveryBranchId(), r.getBookingBranchId());
        }
    },
    OUT_FOR_DELIVERY("Out for Delivery", EnumSet.of(ShipmentStatus.OUT_FOR_DELIVERY)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return first(r.getCurrentLocationId(), r.getDeliveryBranchId(), r.getBookingBranchId());
        }
    },
    /** Delivered with no POD verification run on file at all. */
    PENDING_POD_UPLOAD("Pending POD Upload", EnumSet.of(ShipmentStatus.DELIVERED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return first(r.getDeliveryBranchId(), r.getCurrentLocationId(), r.getBookingBranchId());
        }
    };

    private final String label;
    private final Set<ShipmentStatus> statuses;

    OperationsStage(String label, Set<ShipmentStatus> statuses) {
        this.label = label;
        this.statuses = statuses;
    }

    public String label() {
        return label;
    }

    public Set<ShipmentStatus> statuses() {
        return statuses;
    }

    abstract UUID actingBranch(OperationsRow row);

    private static UUID first(UUID... ids) {
        for (UUID id : ids) {
            if (id != null) {
                return id;
            }
        }
        return null;
    }
}
