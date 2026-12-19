package com.courier.modules.customer.domain;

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

/** Customer list filtered by parent: the parent itself or any of its children. */
class CustomerSpecificationsParentTest {

    @Test
    @SuppressWarnings("unchecked")
    void parentFilterMatchesParentOrChildren() {
        UUID parent = UUID.randomUUID();
        Root<Customer> root = mock(Root.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path<Object> id = mock(Path.class);
        Path<Object> parentId = mock(Path.class);
        Predicate isParent = mock(Predicate.class);
        Predicate isChild = mock(Predicate.class);
        when(root.get("id")).thenReturn(id);
        when(root.get("parentCustomerId")).thenReturn(parentId);
        when(cb.equal(id, parent)).thenReturn(isParent);
        when(cb.equal(parentId, parent)).thenReturn(isChild);
        when(cb.and(any(Predicate[].class))).thenReturn(mock(Predicate.class));

        CustomerCriteria criteria = new CustomerCriteria(null, null, null, null, null, parent);
        CustomerSpecifications.matching(criteria).toPredicate(root, mock(CriteriaQuery.class), cb);

        verify(cb).or(isParent, isChild);
    }
}
