package com.courier.modules.districtfreight.domain;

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
public interface CpBoxRateRepository extends JpaRepository<CpBoxRate, UUID> {

    @Query("select r from CpBoxRate r where r.id = :id and r.companyId = :companyId")
    Optional<CpBoxRate> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** The row that prices a booking. */
    @Query("""
            select r from CpBoxRate r where r.companyId = :companyId and r.branchId = :branchId
              and r.districtId = :districtId
              and r.status = com.courier.modules.districtfreight.domain.DistrictFreightStatus.ACTIVE
            """)
    Optional<CpBoxRate> findActive(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                                   @Param("districtId") UUID districtId);

    /**
     * The live rows in any status, for the one-row-per-CP-and-district guard. A locking read: it sees
     * rows committed after this transaction started, which a plain read under REPEATABLE READ may not.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CpBoxRate r where r.companyId = :companyId and r.branchId = :branchId "
            + "and r.districtId = :districtId")
    List<CpBoxRate> findByBranchAndDistrict(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId,
                                            @Param("districtId") UUID districtId);

    @Query("select r from CpBoxRate r where r.companyId = :companyId and r.branchId = :branchId")
    List<CpBoxRate> findByBranch(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId);

    /** Locks the branch's row until commit, so writes to one CP's box rates run one at a time. */
    default Optional<byte[]> lockBranch(UUID companyId, UUID branchId) {
        return lockBranchRow(TimeOrderedUuid.toBytes(companyId), TimeOrderedUuid.toBytes(branchId));
    }

    @Query(value = "SELECT id FROM branches WHERE id = :branchId AND company_id = :companyId FOR UPDATE",
            nativeQuery = true)
    Optional<byte[]> lockBranchRow(@Param("companyId") byte[] companyId, @Param("branchId") byte[] branchId);
}
