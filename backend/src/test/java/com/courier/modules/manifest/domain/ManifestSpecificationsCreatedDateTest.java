package com.courier.modules.manifest.domain;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The Hub Reports "Manifests Created" tab filters on the created day, in India time. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ManifestSpecificationsCreatedDateTest {

    @Mock private Root<Manifest> root;
    @Mock private CriteriaQuery<?> query;
    @Mock private CriteriaBuilder cb;
    @Mock private Path<Instant> createdAt;

    @Test
    @DisplayName("createdFrom/createdTo bound createdAt by whole India days, the end day included")
    @SuppressWarnings("unchecked")
    void boundsCreatedAtByIndiaDays() {
        when(root.<Instant>get("createdAt")).thenReturn(createdAt);
        ManifestCriteria criteria = new ManifestCriteria(null, null, null, null, null, false,
                LocalDate.of(2026, 12, 30), LocalDate.of(2026, 12, 31));

        ManifestSpecifications.matching(criteria).toPredicate(root, query, cb);

        // 30 Dec 00:00 IST = 29 Dec 18:30 UTC; the day after 31 Dec starts 31 Dec 18:30 UTC.
        verify(cb).greaterThanOrEqualTo(createdAt, Instant.parse("2026-12-29T18:30:00Z"));
        verify(cb).lessThan(createdAt, Instant.parse("2026-12-31T18:30:00Z"));
    }

    @Test
    @DisplayName("without dates createdAt is not constrained, as before")
    @SuppressWarnings("unchecked")
    void noDatesNoBound() {
        when(root.<Instant>get("createdAt")).thenReturn(createdAt);

        ManifestSpecifications.matching(new ManifestCriteria(null, null, null, null))
                .toPredicate(root, query, cb);

        verify(cb, never()).greaterThanOrEqualTo(eq(createdAt), any(Instant.class));
        verify(cb, never()).lessThan(eq(createdAt), any(Instant.class));
    }
}
