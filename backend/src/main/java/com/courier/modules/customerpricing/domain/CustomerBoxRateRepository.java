package com.courier.modules.customerpricing.domain;

import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Soft-deleted rows are hidden from every query by the entity's {@code @SQLRestriction}. */
public interface CustomerBoxRateRepository extends JpaRepository<CustomerBoxRate, UUID> {

    @Query("select r from CustomerBoxRate r where r.id = :id and r.companyId = :companyId")
    Optional<CustomerBoxRate> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** The row that prices a booking. A null {@code fromDistrictId} matches nothing (SQL {@code = NULL}). */
    @Query("""
            select r from CustomerBoxRate r where r.companyId = :companyId and r.customerId = :customerId
              and r.fromDistrictId = :fromDistrictId and r.districtId = :toDistrictId
              and r.status = com.courier.modules.customerpricing.domain.ZoneStatus.ACTIVE
            """)
    Optional<CustomerBoxRate> findActive(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId,
                                         @Param("fromDistrictId") UUID fromDistrictId,
                                         @Param("toDistrictId") UUID toDistrictId);

    /** The live row in any status. */
    @Query("select r from CustomerBoxRate r where r.companyId = :companyId and r.customerId = :customerId "
            + "and r.fromDistrictId = :fromDistrictId and r.districtId = :toDistrictId")
    Optional<CustomerBoxRate> findByCustomerAndDistricts(@Param("companyId") UUID companyId,
                                                         @Param("customerId") UUID customerId,
                                                         @Param("fromDistrictId") UUID fromDistrictId,
                                                         @Param("toDistrictId") UUID toDistrictId);

    /**
     * {@link #findByCustomerAndDistricts} as a locking read, for the one-row-per-From-and-To guard: it sees
     * rows committed after this transaction started, which a plain read under REPEATABLE READ may not.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CustomerBoxRate r where r.companyId = :companyId and r.customerId = :customerId "
            + "and r.fromDistrictId = :fromDistrictId and r.districtId = :toDistrictId")
    List<CustomerBoxRate> lockByCustomerAndDistricts(@Param("companyId") UUID companyId,
                                                     @Param("customerId") UUID customerId,
                                                     @Param("fromDistrictId") UUID fromDistrictId,
                                                     @Param("toDistrictId") UUID toDistrictId);

    @Query("select r from CustomerBoxRate r where r.companyId = :companyId and r.customerId = :customerId")
    List<CustomerBoxRate> findByCustomer(@Param("companyId") UUID companyId, @Param("customerId") UUID customerId);

    @Query("select r from CustomerBoxRate r where r.companyId = :companyId and r.customerId = :customerId "
            + "and r.fromDistrictId = :fromDistrictId")
    List<CustomerBoxRate> findByCustomerAndFromDistrict(@Param("companyId") UUID companyId,
                                                        @Param("customerId") UUID customerId,
                                                        @Param("fromDistrictId") UUID fromDistrictId);

    /** Locks the customer's row until commit, so writes to one customer's box rates run one at a time. */
    default Optional<byte[]> lockCustomer(UUID companyId, UUID customerId) {
        return lockCustomerRow(TimeOrderedUuid.toBytes(companyId), TimeOrderedUuid.toBytes(customerId));
    }

    @Query(value = "SELECT id FROM customers WHERE id = :customerId AND company_id = :companyId FOR UPDATE",
            nativeQuery = true)
    Optional<byte[]> lockCustomerRow(@Param("companyId") byte[] companyId, @Param("customerId") byte[] customerId);
}
