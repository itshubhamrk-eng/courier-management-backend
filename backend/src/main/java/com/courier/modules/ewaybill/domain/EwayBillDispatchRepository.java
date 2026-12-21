package com.courier.modules.ewaybill.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EwayBillDispatchRepository extends JpaRepository<EwayBillDispatch, UUID> {

    /** Across companies, oldest first: what the dispatch itself did not finish. */
    @Query("select d from EwayBillDispatch d where d.createdAt < :before order by d.createdAt asc")
    List<EwayBillDispatch> findLeftOver(@Param("before") Instant before, Pageable page);

    @Modifying
    @Query("delete from EwayBillDispatch d where d.id = :id and d.companyId = :companyId")
    void remove(@Param("id") UUID id, @Param("companyId") UUID companyId);
}
