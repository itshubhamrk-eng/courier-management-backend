package com.courier.modules.ewaybill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EwayBillEventRepository extends JpaRepository<EwayBillEvent, UUID> {

    @Query("select e from EwayBillEvent e where e.ewayBillId = :ewayBillId and e.companyId = :companyId "
            + "order by e.attemptedAt desc")
    List<EwayBillEvent> findAllByEwayBillIdWithinCompany(@Param("ewayBillId") UUID ewayBillId,
                                                         @Param("companyId") UUID companyId);
}
