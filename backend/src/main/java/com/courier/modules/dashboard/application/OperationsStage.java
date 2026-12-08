package com.courier.modules.dashboard.application;

import com.courier.modules.shipment.domain.ShipmentRepository.OperationsRow;
import com.courier.modules.shipment.domain.ShipmentStatus;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * The Operations Dashboard's pipeline stages. Each owns the shipment statuses it counts. A shipment
 * is counted at the branch where it physically is right now (its current location, which is
 * its booking branch until a branch in-scans it), so a branch's count for a stage is "shipments
 * sitting at this branch in that status" — including ones dispatched and still in transit from it.
 */
public enum OperationsStage {

    /** Booked, not yet on a manifest creation. */
    BOOKED("Booked", EnumSet.of(ShipmentStatus.BOOKED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** Waiting for its manifest creation, e.g. hub-direct or returned from a cancelled manifest. */
    READY_FOR_MANIFEST("Ready for Manifest", EnumSet.of(ShipmentStatus.READY_FOR_MANIFEST)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    PENDING_MANIFEST_FINALIZATION("Pending Manifest Finalization", EnumSet.of(ShipmentStatus.MANIFEST_CREATED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    PENDING_MANIFEST_INSCAN("Pending Manifest In-Scan", EnumSet.of(ShipmentStatus.DISPATCHED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    IN_SCAN("In Scan (Pending Delivery)", EnumSet.of(ShipmentStatus.IN_SCAN)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    OUT_FOR_DELIVERY("Out for Delivery", EnumSet.of(ShipmentStatus.OUT_FOR_DELIVERY)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** Delivered with no POD verification run on file at all. */
    PENDING_POD_UPLOAD("Pending POD Upload", EnumSet.of(ShipmentStatus.DELIVERED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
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

    /** The branch the shipment is at now; the booking branch while no location is recorded. */
    private static UUID where(OperationsRow r) {
        return first(r.getCurrentLocationId(), r.getBookingBranchId(), r.getDeliveryBranchId());
    }

    private static UUID first(UUID... ids) {
        for (UUID id : ids) {
            if (id != null) {
                return id;
            }
        }
        return null;
    }
}
