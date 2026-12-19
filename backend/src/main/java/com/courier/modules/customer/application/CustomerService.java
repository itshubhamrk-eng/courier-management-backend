package com.courier.modules.customer.application;

import com.courier.modules.customer.application.command.CreateCustomerCommand;
import com.courier.modules.customer.application.command.UpdateCustomerCommand;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.customer.domain.CustomerCriteria;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

/**
 * Use cases for customers — reusable master data, independent of Shipment Order.
 *
 * <p><b>Audiences:</b>
 * <ul>
 *   <li>{@code COMPANY_ADMIN} — full management.</li>
 *   <li>{@code BRANCH_MANAGER} / {@code OPERATOR} — create and update while booking a
 *       shipment at the counter; neither deletes, activates or deactivates a customer.</li>
 *   <li>Any other authenticated user of the company — read only.</li>
 * </ul>
 * A {@code SUPER_ADMIN} never reaches a customer at all — it is a company's own
 * operational record (see the invariant in {@code MEMORY/AI_CONTEXT.md}).
 */
public interface CustomerService {

    Customer create(CreateCustomerCommand command);

    /**
     * Reuses an existing customer matched by exact mobile number, or creates a bare-bones
     * {@code INDIVIDUAL} one from a booking-time name + mobile — so Shipment Booking's
     * sender/receiver are captured as reusable master data without the counter re-typing a
     * customer that already exists. Returns {@code null} without writing anything if
     * {@code mobile} is blank (booking still allows a contact-less party in some flows).
     */
    Customer findOrCreateForBooking(String fullName, String mobile);

    Customer update(UUID id, UpdateCustomerCommand command);

    Customer getById(UUID id);

    Page<Customer> search(CustomerCriteria criteria, Pageable pageable);

    Customer activate(UUID id);

    Customer deactivate(UUID id);

    /** A parent business customer's child customers. */
    java.util.List<Customer> children(UUID parentId);

    /** Makes every listed customer a child of {@code parentId}, moving any that had another
     *  parent; all or none. */
    java.util.List<Customer> addChildren(UUID parentId, java.util.List<UUID> childIds);

    /** Unlinks one child from its parent. */
    void removeChild(UUID parentId, UUID childId);

    /** The parent itself plus its children: what a "parent customer" report filter matches.
     *  Never empty; an unknown id gives just that id, which matches nothing. */
    java.util.List<UUID> groupIds(UUID parentId);

    /** Every customer that has at least one child. */
    java.util.List<Customer> parents();
}
