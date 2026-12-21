package com.courier.modules.manifest.application;

import com.courier.modules.shipment.application.event.ShipmentEvent;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Completes a dispatched manifest once the next stop has in-scanned every shipment on it.
 *
 * <p>AFTER_COMMIT and {@code REQUIRES_NEW} on purpose: two people receiving the last two shipments at
 * the same time cannot see each other's uncommitted scan, so a check inside the in-scan's own
 * transaction could find one shipment outstanding on both sides and leave the manifest open for good.
 * Checked after commit, the later of the two always sees both. A failure here is logged and never
 * undoes the receipt.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ManifestReceivedListener {

    private final ManifestService manifestService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.InScanned event) {
        if (event.manifestId() == null) {
            return;
        }
        try {
            CompanyContext.runAs(event.companyId(),
                    () -> manifestService.completeIfReceived(event.manifestId(), event.occurredAt()));
        } catch (RuntimeException e) {
            log.error("Could not complete manifest {} after shipment {} was received; it stays dispatched",
                    event.manifestId(), event.shipmentId(), e);
        }
    }
}
