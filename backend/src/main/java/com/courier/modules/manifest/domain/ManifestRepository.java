package com.courier.modules.manifest.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ManifestRepository extends JpaRepository<Manifest, UUID>,
        JpaSpecificationExecutor<Manifest> {

    @Query("select m from Manifest m where m.id = :id and m.companyId = :companyId")
    Optional<Manifest> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Same, holding the row until commit: whoever comes second reads what the first one wrote. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Manifest m where m.id = :id and m.companyId = :companyId")
    Optional<Manifest> findByIdForUpdate(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Several manifests of one company at once, for a report that names them per row. */
    java.util.List<Manifest> findAllByCompanyIdAndIdIn(UUID companyId, java.util.Collection<UUID> ids);

    boolean existsByCompanyIdAndManifestNumber(UUID companyId, String manifestNumber);

    /** Backs the Company Overview "Manifests Awaiting Dispatch" action-required tile. */
    long countByCompanyIdAndStatus(UUID companyId, ManifestStatus status);

    /** Backs the Branch Overview "Manifests Awaiting Dispatch" tile: manifests originating
     *  from the caller's own branch specifically, not the whole company. */
    long countByCompanyIdAndBookingBranchIdAndStatus(UUID companyId, UUID bookingBranchId, ManifestStatus status);
}
