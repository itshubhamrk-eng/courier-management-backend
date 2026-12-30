package com.courier.modules.crossing.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Read side of Hub Reports' "Shipments Received at Hub": one row per receive scan, read from
 * the shipment timeline — a {@code DISPATCHED -> IN_SCAN} (final branch) or
 * {@code DISPATCHED -> READY_FOR_MANIFEST} (crossing hub) entry recorded at the hub. Every
 * method takes the company explicitly; none relies on the Hibernate company filter.
 */
public interface HubReceivedQueries {

    /** One page of receive scans, newest first. */
    Page<ReceivedScan> received(Filter filter, Pageable pageable);

    /** Count, boxes and weight over every scan the filter matches, summed in the database. */
    Totals totals(Filter filter);

    /** Every {@code DISPATCHED} timeline entry of these shipments: which branch sent them, on which manifest. */
    List<DispatchLeg> dispatchLegs(UUID companyId, Collection<UUID> shipmentIds);

    List<ManifestRef> manifests(UUID companyId, Collection<UUID> manifestIds);

    /** {@code [from, to)}; {@code search} trimmed, null for none. */
    record Filter(UUID companyId, UUID hubBranchId, Instant from, Instant to, String search) {
    }

    record ReceivedScan(UUID historyId, Instant receivedAt, UUID shipmentId, String shipmentNumber,
                        String trackingNumber, UUID manifestId, String toCity, UUID deliveryBranchId,
                        Integer boxes, BigDecimal weight, UUID receivedBy) {
    }

    record Totals(long count, long boxes, BigDecimal weight) {
    }

    record DispatchLeg(UUID shipmentId, Instant dispatchedAt, UUID fromBranchId, UUID manifestId) {
    }

    record ManifestRef(UUID id, String manifestNumber, UUID bookingBranchId) {
    }
}
