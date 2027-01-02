package com.courier.modules.shipment.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

/**
 * Criteria API predicates for the shipment search. All combine with {@code AND}; an
 * absent filter contributes nothing. Company scoping is the Hibernate filter's job, not
 * this class's, the same convention {@code CustomerSpecifications} follows.
 */
public final class ShipmentSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private ShipmentSpecifications() {
    }

    public static Specification<Shipment> matching(ShipmentCriteria criteria) {
        ShipmentCriteria safe = criteria == null ? ShipmentCriteria.none() : criteria;

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (safe.statuses() != null && !safe.statuses().isEmpty()) {
                predicates.add(root.get("status").in(safe.statuses()));
            }
            if (safe.bookingBranchId() != null) {
                // A hub's "Book on behalf of" shipments count as its bookings too (only hubs book on behalf).
                predicates.add(cb.or(cb.equal(root.get("bookingBranchId"), safe.bookingBranchId()),
                        cb.equal(root.get("bookedByBranchId"), safe.bookingBranchId())));
            }
            if (safe.deliveryBranchId() != null) {
                predicates.add(cb.equal(root.get("deliveryBranchId"), safe.deliveryBranchId()));
            }
            if (safe.currentLocationId() != null) {
                predicates.add(cb.equal(root.get("currentLocationId"), safe.currentLocationId()));
            }
            if (safe.nextLocationId() != null) {
                predicates.add(cb.equal(root.get("nextLocationId"), safe.nextLocationId()));
            }
            if (safe.manifestId() != null) {
                predicates.add(cb.equal(root.get("manifestId"), safe.manifestId()));
            }
            if (safe.bookingDateFrom() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("bookingDate"), safe.bookingDateFrom()));
            }
            if (safe.bookingDateTo() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("bookingDate"), safe.bookingDateTo()));
            }
            if (safe.paymentModeId() != null) {
                predicates.add(cb.equal(root.get("paymentModeId"), safe.paymentModeId()));
            }
            if (hasText(safe.toCity())) {
                predicates.add(cb.equal(cb.lower(root.get("toCity")), safe.toCity().trim().toLowerCase()));
            }
            if (safe.flowType() != null) {
                predicates.add(cb.equal(root.get("flowType"), safe.flowType()));
            }
            if (Boolean.TRUE.equals(safe.excludeLegacy())) {
                predicates.add(cb.isFalse(root.get("legacyImport")));
            }
            if (Boolean.TRUE.equals(safe.rateNotSet())) {
                predicates.add(cb.isTrue(root.get("rateNotSet")));
            }
            if (Boolean.TRUE.equals(safe.unassignedDeliveryBranch())) {
                predicates.add(cb.isNull(root.get("deliveryBranchId")));
            }
            if (safe.pendingDeliveryAt() != null) {
                predicates.add(cb.or(
                        cb.and(cb.equal(root.get("deliveryBranchId"), safe.pendingDeliveryAt()),
                                cb.notEqual(root.get("status"), ShipmentStatus.READY_FOR_MANIFEST)),
                        cb.and(cb.isNull(root.get("deliveryBranchId")),
                                cb.equal(root.get("currentLocationId"), safe.pendingDeliveryAt()))));
            }
            if (safe.awaitingPickup() != null) {
                Predicate awaiting = cb.and(cb.equal(root.get("bookedAt"), BookedAt.CUSTOMER),
                        cb.isNull(root.get("pickupReceivedAt")));
                predicates.add(safe.awaitingPickup() ? awaiting : cb.not(awaiting));
            }
            if (hasText(safe.search())) {
                String pattern = "%" + escapeLike(safe.search().trim().toLowerCase()) + "%";
                List<Predicate> any = new ArrayList<>(List.of(
                        cb.like(cb.lower(root.get("shipmentNumber")), pattern, LIKE_ESCAPE),
                        cb.like(cb.lower(root.get("trackingNumber")), pattern, LIKE_ESCAPE)));
                // A scanned label's package id also finds its shipment, by shipment number or AWB.
                PackageId.parse(safe.search()).ifPresent(p -> {
                    any.add(cb.equal(cb.lower(root.get("shipmentNumber")), p.number().toLowerCase()));
                    any.add(cb.equal(cb.lower(root.get("trackingNumber")), p.number().toLowerCase()));
                });
                predicates.add(cb.or(any.toArray(Predicate[]::new)));
            }

            return predicates.isEmpty()
                    ? cb.conjunction()
                    : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /** Shipments booked for any of these business customers; an empty list matches nothing. */
    public static Specification<Shipment> forBusinessCustomers(java.util.List<java.util.UUID> customerIds) {
        return (root, query, cb) -> customerIds == null || customerIds.isEmpty()
                ? cb.disjunction()
                : root.get("businessCustomerId").in(customerIds);
    }

    private static String escapeLike(String raw) {
        return raw.replace(String.valueOf(LIKE_ESCAPE), LIKE_ESCAPE + "\\")
                .replace("%", LIKE_ESCAPE + "%")
                .replace("_", LIKE_ESCAPE + "_");
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
