package com.courier.modules.shipment.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ShipmentInvoiceRepository extends JpaRepository<ShipmentInvoice, UUID> {

    @Query("select i from ShipmentInvoice i where i.shipmentId = :shipmentId and i.companyId = :companyId "
            + "order by i.sortOrder asc, i.createdAt asc")
    List<ShipmentInvoice> findAllByShipmentIdWithinCompany(@Param("shipmentId") UUID shipmentId,
                                                           @Param("companyId") UUID companyId);

    @Query("select i from ShipmentInvoice i where i.shipmentId in :shipmentIds and i.companyId = :companyId "
            + "order by i.sortOrder asc, i.createdAt asc")
    List<ShipmentInvoice> findAllByShipmentIdInWithinCompany(@Param("shipmentIds") Collection<UUID> shipmentIds,
                                                             @Param("companyId") UUID companyId);
}
