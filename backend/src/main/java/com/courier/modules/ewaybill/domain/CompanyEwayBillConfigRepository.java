package com.courier.modules.ewaybill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompanyEwayBillConfigRepository extends JpaRepository<CompanyEwayBillConfig, UUID> {

    @Query("select c from CompanyEwayBillConfig c where c.companyId = :companyId order by c.gstin asc")
    List<CompanyEwayBillConfig> findAllWithinCompany(@Param("companyId") UUID companyId);

    @Query("select c from CompanyEwayBillConfig c where c.id = :id and c.companyId = :companyId")
    Optional<CompanyEwayBillConfig> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select c from CompanyEwayBillConfig c where c.gstin = :gstin and c.companyId = :companyId")
    Optional<CompanyEwayBillConfig> findByGstinWithinCompany(@Param("gstin") String gstin,
                                                             @Param("companyId") UUID companyId);
}
