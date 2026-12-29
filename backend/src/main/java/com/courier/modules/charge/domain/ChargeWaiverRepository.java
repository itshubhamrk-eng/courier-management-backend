package com.courier.modules.charge.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Live (not soft-deleted) charge waivers, within a company. */
public interface ChargeWaiverRepository extends JpaRepository<ChargeWaiver, UUID> {

    @Query("select w from ChargeWaiver w where w.companyId = :companyId and w.branchId = :branchId")
    List<ChargeWaiver> findByBranch(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId);

    @Query("select w.chargeId from ChargeWaiver w where w.companyId = :companyId and w.branchId = :branchId")
    List<UUID> findWaivedChargeIds(@Param("companyId") UUID companyId, @Param("branchId") UUID branchId);
}
