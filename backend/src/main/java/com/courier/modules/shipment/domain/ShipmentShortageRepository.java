package com.courier.modules.shipment.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Short shipments recorded at In Scan — see {@link ShipmentShortage}. */
public interface ShipmentShortageRepository extends JpaRepository<ShipmentShortage, UUID> {

    @Query("select s from ShipmentShortage s where s.companyId = :companyId and s.shipmentId = :shipmentId "
            + "and s.receivedAt is null")
    List<ShipmentShortage> findOpenByShipment(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId);

    String REPORT_WHERE = " where x.companyId = :companyId and x.reportedAt >= :from and x.reportedAt < :to"
            + " and (:status = 'ALL' or (:status = 'OPEN' and x.receivedAt is null)"
            + "      or (:status = 'RECEIVED' and x.receivedAt is not null))"
            + " and (:branchId is null or x.receivingBranchId = :branchId or m.bookingBranchId = :branchId"
            + "      or s.bookingBranchId = :branchId)"
            + " and (:allCustomers = true or s.businessCustomerId in :customerIds)";

    /** Short Shipment Report rows; {@code status} is ALL, OPEN or RECEIVED; {@code branchId} matches the
     *  receiving branch, the manifest's sending branch or the shipment's booking branch. */
    @Query(value = "select new com.courier.modules.shipment.domain.ShortageReportRow(x.id, x.reportedAt, x.manifestNumber,"
            + " m.bookingBranchId, x.receivingBranchId, x.trackingNumber, x.shipmentNumber, s.id, s.bookingBranchId,"
            + " s.deliveryBranchId, x.packagesScanned, x.packagesTotal, x.ticketNumber, x.receivedAt, x.receivedBranchId,"
            + " s.status)"
            + " from ShipmentShortage x join Shipment s on s.id = x.shipmentId"
            + " left join Manifest m on m.id = x.manifestId" + REPORT_WHERE,
            countQuery = "select count(x) from ShipmentShortage x join Shipment s on s.id = x.shipmentId"
            + " left join Manifest m on m.id = x.manifestId" + REPORT_WHERE)
    Page<ShortageReportRow> report(@Param("companyId") UUID companyId, @Param("from") Instant from, @Param("to") Instant to,
                                   @Param("status") String status, @Param("branchId") UUID branchId,
                                   @Param("allCustomers") boolean allCustomers,
                                   @Param("customerIds") java.util.Collection<UUID> customerIds, Pageable pageable);
}
