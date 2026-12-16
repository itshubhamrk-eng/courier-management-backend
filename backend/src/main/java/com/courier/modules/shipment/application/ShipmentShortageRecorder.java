package com.courier.modules.shipment.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentShortage;
import com.courier.modules.shipment.domain.ShipmentShortageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Keeps {@code shipment_shortages} in step with In Scan: a {@link ShipmentEvent.ShortageReported} opens
 * (or refreshes) one row per short shipment, an {@link ShipmentEvent.InScanned} closes the shipment's
 * open rows. Runs inside the In Scan's own transaction, so the report never disagrees with it.
 */
@Component
@RequiredArgsConstructor
public class ShipmentShortageRecorder {

    private final ShipmentRepository shipments;
    private final ShipmentShortageRepository shortages;

    @EventListener
    public void on(ShipmentEvent.ShortageReported event) {
        for (ShipmentEvent.ShortEntry entry : event.entries()) {
            Optional<Shipment> found = shipments.findByCompanyIdAndTrackingNumber(event.companyId(), entry.trackingNumber());
            if (found.isEmpty()) {
                continue;
            }
            Shipment shipment = found.get();
            Integer total = entry.packagesTotal() != null ? entry.packagesTotal()
                    : (shipment.getNumberOfPackages() == null ? 1 : shipment.getNumberOfPackages());
            int scanned = entry.packagesScanned() == null ? 0 : entry.packagesScanned();
            List<ShipmentShortage> open = shortages.findOpenByShipment(event.companyId(), shipment.getId());
            ShipmentShortage row = open.isEmpty()
                    ? ShipmentShortage.builder().shipmentId(shipment.getId()).trackingNumber(entry.trackingNumber())
                        .shipmentNumber(shipment.getShipmentNumber()).manifestId(shipment.getManifestId())
                        .reportedAt(event.occurredAt()).build()
                    : open.get(0);
            row.setManifestNumber(event.manifestNumber() != null ? event.manifestNumber() : row.getManifestNumber());
            row.setReceivingBranchId(event.receivingBranchId());
            row.setPackagesScanned(scanned);
            row.setPackagesTotal(total);
            if (event.ticketNumber() != null) {
                row.setTicketNumber(event.ticketNumber());
            }
            shortages.save(row);
        }
    }

    @EventListener
    public void on(ShipmentEvent.InScanned event) {
        for (ShipmentShortage row : shortages.findOpenByShipment(event.companyId(), event.shipmentId())) {
            row.setReceivedAt(event.occurredAt());
            row.setReceivedBranchId(event.branchId());
            shortages.save(row);
        }
    }
}
