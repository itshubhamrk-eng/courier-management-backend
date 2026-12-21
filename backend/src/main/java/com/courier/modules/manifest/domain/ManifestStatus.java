package com.courier.modules.manifest.domain;

/**
 * A manifest's own lifecycle — distinct from, and much shorter than, the shipment status
 * graph it groups: {@code CREATED} (shipments are being scanned onto it) -&gt;
 * {@code DISPATCHED} (vehicle and driver assigned, gone from the branch) -&gt;
 * {@code COMPLETED} (every shipment on it was in-scanned at the next stop; see
 * {@code ManifestReceivedListener}). A manifest received short stays {@code DISPATCHED}, and so
 * does a Direct Company Delivery one, which no branch ever receives.
 */
public enum ManifestStatus {
    CREATED,
    DISPATCHED,
    COMPLETED,
    /** Every shipment on a still-open manifest creation was cancelled, so the manifest creation was cancelled with it. */
    CANCELLED
}
