package com.courier.modules.manifest.domain;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What Manifest needs from Hub Operations' out-scan ledger to <em>write</em> to it — the
 * counterpart of {@link HubOutScanCheckPort}. The consumer (Manifest) owns this interface;
 * {@code modules/crossing} supplies the adapter, since it owns {@code HubOutScan}.
 * Manifest never depends on Crossing's entities or repositories directly.
 */
public interface HubOutScanRecordPort {

    /** Records every package (1..count) of each shipment as out-scanned against the manifest,
     *  at the given hub. */
    void record(UUID manifestId, String manifestNumber, UUID hubBranchId,
                Map<UUID, Integer> packagesByShipment, UUID scannedBy);

    /** Number of shipments already out-scanned against this manifest. */
    int countScanned(UUID companyId, UUID manifestId);
}
