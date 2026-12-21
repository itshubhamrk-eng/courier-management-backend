package com.courier.modules.ewaybill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EwayBillConsignorRepository extends JpaRepository<EwayBillConsignor, UUID> {

    @Query("select c from EwayBillConsignor c where c.companyId = :companyId order by c.name asc")
    List<EwayBillConsignor> findAllWithinCompany(@Param("companyId") UUID companyId);

    @Query("select c from EwayBillConsignor c where c.id = :id and c.companyId = :companyId")
    Optional<EwayBillConsignor> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    @Query("select c from EwayBillConsignor c where c.gstin = :gstin and c.companyId = :companyId")
    Optional<EwayBillConsignor> findByGstinWithinCompany(@Param("gstin") String gstin,
                                                         @Param("companyId") UUID companyId);
}
