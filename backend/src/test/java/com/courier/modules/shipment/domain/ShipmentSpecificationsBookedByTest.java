package com.courier.modules.shipment.domain;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A booking-branch filter also finds what that hub booked on behalf of a branch. */
class ShipmentSpecificationsBookedByTest {

    @Test
    @SuppressWarnings("unchecked")
    void bookingBranchFilter_alsoMatchesBookedByThatBranch() {
        Root<Shipment> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        UUID hub = UUID.randomUUID();
        Path<Object> booking = mock(Path.class);
        Path<Object> bookedBy = mock(Path.class);
        when(root.get("bookingBranchId")).thenReturn(booking);
        when(root.get("bookedByBranchId")).thenReturn(bookedBy);
        Predicate byBooking = mock(Predicate.class);
        Predicate byBookedBy = mock(Predicate.class);
        when(cb.equal(booking, hub)).thenReturn(byBooking);
        when(cb.equal(bookedBy, hub)).thenReturn(byBookedBy);
        when(cb.or(any(Predicate.class), any(Predicate.class))).thenReturn(mock(Predicate.class));

        ShipmentCriteria criteria = new ShipmentCriteria(null, hub, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);
        ShipmentSpecifications.matching(criteria).toPredicate(root, query, cb);

        verify(cb).or(byBooking, byBookedBy);
    }
}
