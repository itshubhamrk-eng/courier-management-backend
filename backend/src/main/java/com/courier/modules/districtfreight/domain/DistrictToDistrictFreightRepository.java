package com.courier.modules.districtfreight.domain;

import com.courier.shared.domain.TimeOrderedUuid;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

/**
 * District-to-district rate rows, within a company. As on {@link DistrictLevelFreightRepository},
 * the duplicate-pair checks are native so they also see soft-deleted rows (the unique keys do not
 * reference {@code deleted}).
 */
public interface DistrictToDistrictFreightRepository
        extends JpaRepository<DistrictToDistrictFreight, UUID>, JpaSpecificationExecutor<DistrictToDistrictFreight> {

    Optional<DistrictToDistrictFreight> findByCompanyIdAndFromDistrictIdAndToDistrictId(
            UUID companyId, UUID fromDistrictId, UUID toDistrictId);

    Optional<DistrictToDistrictFreight> findByCompanyIdAndFromDistrictIdAndToStateId(
            UUID companyId, UUID fromDistrictId, UUID toStateId);

    @Query("select f from DistrictToDistrictFreight f where f.id = :id and f.companyId = :companyId")
    Optional<DistrictToDistrictFreight> findByIdWithinCompany(@Param("id") UUID id,
                                                              @Param("companyId") UUID companyId);

    default boolean isDistrictPairTaken(UUID companyId, UUID fromDistrictId, UUID toDistrictId, UUID excludeId) {
        return countByDistrictPairIncludingDeleted(TimeOrderedUuid.toBytes(companyId),
                TimeOrderedUuid.toBytes(fromDistrictId), TimeOrderedUuid.toBytes(toDistrictId),
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    default boolean isStatePairTaken(UUID companyId, UUID fromDistrictId, UUID toStateId, UUID excludeId) {
        return countByStatePairIncludingDeleted(TimeOrderedUuid.toBytes(companyId),
                TimeOrderedUuid.toBytes(fromDistrictId), TimeOrderedUuid.toBytes(toStateId),
                excludeId == null ? null : TimeOrderedUuid.toBytes(excludeId)) > 0;
    }

    @Query(value = """
            SELECT COUNT(*) FROM district_to_district_freight
            WHERE company_id = :companyId AND from_district_id = :fromDistrictId
              AND to_district_id = :toDistrictId AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByDistrictPairIncludingDeleted(@Param("companyId") byte[] companyId,
                                             @Param("fromDistrictId") byte[] fromDistrictId,
                                             @Param("toDistrictId") byte[] toDistrictId,
                                             @Param("excludeId") byte[] excludeId);

    @Query(value = """
            SELECT COUNT(*) FROM district_to_district_freight
            WHERE company_id = :companyId AND from_district_id = :fromDistrictId
              AND to_state_id = :toStateId AND (:excludeId IS NULL OR id <> :excludeId)
            """, nativeQuery = true)
    long countByStatePairIncludingDeleted(@Param("companyId") byte[] companyId,
                                          @Param("fromDistrictId") byte[] fromDistrictId,
                                          @Param("toStateId") byte[] toStateId,
                                          @Param("excludeId") byte[] excludeId);
}
