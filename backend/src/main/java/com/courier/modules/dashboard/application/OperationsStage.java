package com.courier.modules.dashboard.application;

import com.courier.modules.shipment.domain.ShipmentRepository.OperationsRow;
import com.courier.modules.shipment.domain.ShipmentStatus;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * The Operations Dashboard's pipeline stages, in the order a shipment moves through them:
 * direct — Booked, Manifest Created, Manifest Finalized, Manifest In-Scan, Out for Delivery
 * (DRS), Delivered; via a hub — the same, with a Manifest In-Scan at Hub followed by the next
 * leg's Manifest Created and Manifest Finalized before the delivery branch's in-scan. Each owns the shipment statuses it counts. A shipment
 * is counted at the branch where it physically is right now (its current location, which is
 * its booking branch until a branch in-scans it), so a branch's count for a stage is "shipments
 * sitting at this branch in that status" — including ones dispatched and still in transit from it.
 */
public enum OperationsStage {

    /** Booked, not yet on any manifest. */
    BOOKED("Booked", EnumSet.of(ShipmentStatus.BOOKED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** On a manifest that is created but not finalized yet. */
    PENDING_MANIFEST_FINALIZATION("Manifest Created", EnumSet.of(ShipmentStatus.MANIFEST_CREATED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** Manifest finalized: on the road, not yet in-scanned at the receiving branch. */
    PENDING_MANIFEST_INSCAN("Manifest Finalized (In Transit)", EnumSet.of(ShipmentStatus.DISPATCHED)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** In-scanned at a crossing hub (or returned there): waiting for its next manifest, or a hub DRS. */
    READY_FOR_MANIFEST("Manifest In-Scan at Hub (Next Manifest Due)", EnumSet.of(ShipmentStatus.READY_FOR_MANIFEST)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** In-scanned at the delivery branch: waiting to go on a DRS. */
    IN_SCAN("Manifest In-Scan (Ready for DRS)", EnumSet.of(ShipmentStatus.IN_SCAN)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** On a DRS, not yet delivered. */
    OUT_FOR_DELIVERY("Out for Delivery (DRS)", EnumSet.of(ShipmentStatus.OUT_FOR_DELIVERY)) {
        @Override
        UUID actingBranch(OperationsRow r) {
            return where(r);
        }
    },
    /** Delivered with no POD verification run on file at all. */
    PENDING_POD_UPLOAD("Delivered (POD Pending)", EnumSet.of(ShipmentStatus.DELIVERED)) {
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
