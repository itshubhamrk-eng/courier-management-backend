package com.courier.modules.shipment.domain;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The parent-customer report filter: shipments of any customer in the group. */
class ShipmentSpecificationsParentTest {

    @SuppressWarnings("unchecked")
    private final Root<Shipment> root = mock(Root.class);
    private final CriteriaQuery<?> query = mock(CriteriaQuery.class);
    private final CriteriaBuilder cb = mock(CriteriaBuilder.class);

    @Test
    @SuppressWarnings("unchecked")
    void businessCustomerIdsBecomesInPredicate() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        Path<Object> path = mock(Path.class);
        Predicate in = mock(Predicate.class);
        when(root.get("businessCustomerId")).thenReturn(path);
        when(path.in(ids)).thenReturn(in);

        Predicate result = ShipmentSpecifications.forBusinessCustomers(ids).toPredicate(root, query, cb);

        assertThat(result).isSameAs(in);
    }

    @Test
    void emptyListMatchesNothing() {
        Predicate none = mock(Predicate.class);
        when(cb.disjunction()).thenReturn(none);

        Predicate result = ShipmentSpecifications.forBusinessCustomers(List.of()).toPredicate(root, query, cb);

        assertThat(result).isSameAs(none);
        verify(root, never()).get("businessCustomerId");
    }
}
