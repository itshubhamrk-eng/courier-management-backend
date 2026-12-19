package com.courier.modules.ewaybill.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface EwayBillItemRepository extends JpaRepository<EwayBillItem, UUID> {

    @Query("select i from EwayBillItem i where i.ewayBillId = :ewayBillId and i.companyId = :companyId "
            + "order by i.lineNumber asc")
    List<EwayBillItem> findAllByEwayBillIdWithinCompany(@Param("ewayBillId") UUID ewayBillId,
                                                        @Param("companyId") UUID companyId);

    /** Hard delete, as {@code ShipmentItemRepository} does for its own grid: lines are
     *  replaced whole while a bill is still being prepared, never once it is issued. */
    void deleteAllByEwayBillIdAndCompanyId(UUID ewayBillId, UUID companyId);
}
