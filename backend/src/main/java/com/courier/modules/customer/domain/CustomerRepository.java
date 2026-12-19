package com.courier.modules.customer.domain;

import com.courier.shared.domain.TimeOrderedUuid;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * Customers, within a company.
 *
 * <p>Company-owned: every derived query relies on {@code CompanyContext} being bound.
 * Single-row loads go through {@link #findByIdWithinCompany} — a primary-key load
 * bypasses the Hibernate filter. Uniqueness checks are native and (for the code)
 * count soft-deleted rows, the same reasoning {@code BranchRepository} documents.
 */
public interface CustomerRepository extends JpaRepository<Customer, UUID>,
        JpaSpecificationExecutor<Customer> {

    @Query("select c from Customer c where c.id = :id and c.companyId = :companyId")
    Optional<Customer> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Exact match, not the {@code search} LIKE — used to find-or-create a customer by the
     *  number typed at booking, so a repeat customer is reused rather than duplicated. */
    @Query("select c from Customer c where c.companyId = :companyId and c.mobile = :mobile order by c.createdAt asc")
    java.util.List<Customer> findAllByCompanyIdAndMobile(@Param("companyId") UUID companyId, @Param("mobile") String mobile);

    /** The earliest customer on this number. Usually the only one, but the depots of one
     *  business (same PAN) may share a number — see {@link #isMobileTakenOutsidePan}. */
    default Optional<Customer> findByCompanyIdAndMobile(UUID companyId, String mobile) {
        return findAllByCompanyIdAndMobile(companyId, mobile).stream().findFirst();
    }

    long countByCompanyId(UUID companyId);

    default boolean isCodeTaken(UUID companyId, String customerCode, UUID excludeId) {
        return countByCodeIncludingDeleted(TimeOrderedUuid.toBytes(companyId), customerCode,
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    /**
     * Mobile is unique within the company but, unlike the code, is <b>not</b> reserved
     * past a soft delete — see {@link Customer}'s class comment.
     */
    default boolean isMobileTaken(UUID companyId, String mobile, UUID excludeId) {
        return countByMobile(TimeOrderedUuid.toBytes(companyId), mobile,
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    /**
     * Mobile check for a business customer with PAN {@code pan}: the depots/branches of one
     * business (e.g. 100 Welmade depots, one GSTIN per state but the same PAN) may share one
     * contact number. Taken only when some other customer on the number is not a business
     * customer of that same PAN.
     */
    default boolean isMobileTakenOutsidePan(UUID companyId, String mobile, String pan, UUID excludeId) {
        return countByMobileOutsidePan(TimeOrderedUuid.toBytes(companyId), mobile, pan,
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    @Query(value = """
            SELECT COUNT(*) FROM customers
            WHERE company_id = :companyId AND customer_code = :customerCode
              AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByCodeIncludingDeleted(@Param("companyId") byte[] companyId,
                                     @Param("customerCode") String customerCode,
                                     @Param("excludeId") byte[] excludeId);

    @Query(value = """
            SELECT COUNT(*) FROM customers
            WHERE company_id = :companyId AND mobile = :mobile AND deleted = FALSE
              AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByMobile(@Param("companyId") byte[] companyId,
                       @Param("mobile") String mobile,
                       @Param("excludeId") byte[] excludeId);

    /** PAN of a customer = its PAN field, else characters 3-12 of its GSTIN. */
    @Query(value = """
            SELECT COUNT(*) FROM customers
            WHERE company_id = :companyId AND mobile = :mobile AND deleted = FALSE
              AND (:excludeId IS NULL OR id <> :excludeId)
              AND (customer_type <> 'BUSINESS'
                   OR COALESCE(NULLIF(pan_number, ''), SUBSTRING(gst_number, 3, 10), '') <> :pan)
            """, nativeQuery = true)
    long countByMobileOutsidePan(@Param("companyId") byte[] companyId,
                                 @Param("mobile") String mobile,
                                 @Param("pan") String pan,
                                 @Param("excludeId") byte[] excludeId);

    /** A parent's child customers. */
    java.util.List<Customer> findAllByParentCustomerId(UUID parentCustomerId);

    boolean existsByParentCustomerId(UUID parentCustomerId);

    long countByParentCustomerId(UUID parentCustomerId);

    /** Every customer that has at least one child, by name. */
    @Query("""
            select p from Customer p where exists (select 1 from Customer c where c.parentCustomerId = p.id)
            order by p.companyName, p.firstName
            """)
    java.util.List<Customer> findAllParents();
}
