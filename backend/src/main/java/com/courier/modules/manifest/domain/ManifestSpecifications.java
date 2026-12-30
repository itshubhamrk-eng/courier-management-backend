package com.courier.modules.manifest.domain;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

public final class ManifestSpecifications {

    private static final char LIKE_ESCAPE = '\\';
    /** Report dates are India business days, the same zone {@code BookingSummaryServiceImpl} uses. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private ManifestSpecifications() {
    }

    public static Specification<Manifest> matching(ManifestCriteria criteria) {
        ManifestCriteria safe = criteria == null ? ManifestCriteria.none() : criteria;

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (safe.status() != null) {
                predicates.add(cb.equal(root.get("status"), safe.status()));
            }
            if (safe.dispatched()) {
                predicates.add(root.get("status").in(ManifestStatus.DISPATCHED, ManifestStatus.COMPLETED));
            }
            if (safe.bookingBranchId() != null) {
                predicates.add(cb.equal(root.get("bookingBranchId"), safe.bookingBranchId()));
            }
            if (safe.deliveryBranchId() != null) {
                predicates.add(cb.equal(root.get("deliveryBranchId"), safe.deliveryBranchId()));
            }
            if (safe.flowType() != null) {
                predicates.add(cb.equal(root.get("flowType"), safe.flowType()));
            }
            if (safe.createdFrom() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.<Instant>get("createdAt"),
                        safe.createdFrom().atStartOfDay(BUSINESS_ZONE).toInstant()));
            }
            if (safe.createdTo() != null) {
                predicates.add(cb.lessThan(root.<Instant>get("createdAt"),
                        safe.createdTo().plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant()));
            }
            if (safe.search() != null && !safe.search().isBlank()) {
                String pattern = "%" + escapeLike(safe.search().trim().toLowerCase()) + "%";
                predicates.add(cb.like(cb.lower(root.get("manifestNumber")), pattern, LIKE_ESCAPE));
            }

            return predicates.isEmpty()
                    ? cb.conjunction()
                    : cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String escapeLike(String raw) {
        return raw.replace(String.valueOf(LIKE_ESCAPE), LIKE_ESCAPE + "\\")
                .replace("%", LIKE_ESCAPE + "%")
                .replace("_", LIKE_ESCAPE + "_");
    }
}
