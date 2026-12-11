package com.courier.modules.customerbilling.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingFirmRepository extends JpaRepository<BillingFirm, UUID> {

    @Query("select f from BillingFirm f where f.companyId = :companyId order by f.active desc, f.firmName")
    List<BillingFirm> findAllForCompany(@Param("companyId") UUID companyId);

    @Query("select f from BillingFirm f where f.id = :id and f.companyId = :companyId")
    Optional<BillingFirm> findOne(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Deleted rows included: a prefix, once used, keeps its invoice numbers. */
    @Query(value = "SELECT COUNT(*) FROM billing_firms WHERE company_id = :companyId AND invoice_prefix = :prefix "
            + "AND (:excludeId IS NULL OR id <> :excludeId)", nativeQuery = true)
    long countPrefix(@Param("companyId") byte[] companyId, @Param("prefix") String prefix, @Param("excludeId") byte[] excludeId);
}
