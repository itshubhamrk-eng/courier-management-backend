package com.courier.modules.customer.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.UUID;

/**
 * Advances a company's customer-code counter. {@link #advance} and {@link #nextValue}
 * must run back to back on the same connection within the caller's transaction, the same
 * contract as {@code CompanyTicketSequenceRepository}. A create that fails rolls the
 * counter back with it, so its number is used by the next customer.
 */
public interface CompanyCustomerSequenceRepository extends JpaRepository<CompanyCustomerSequence, UUID> {

    @Modifying
    @Query(value = "INSERT INTO company_customer_sequences (company_id, sequence_value) VALUES (:companyId, LAST_INSERT_ID(1)) "
            + "ON DUPLICATE KEY UPDATE sequence_value = LAST_INSERT_ID(sequence_value + 1)", nativeQuery = true)
    void advance(@Param("companyId") byte[] companyId);

    @Query(value = "SELECT LAST_INSERT_ID()", nativeQuery = true)
    long nextValue();
}
