package com.courier.modules.ewaybill.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EwayBillRepository extends JpaRepository<EwayBill, UUID> {

    @Query("select e from EwayBill e where e.id = :id and e.companyId = :companyId")
    Optional<EwayBill> findByIdWithinCompany(@Param("id") UUID id, @Param("companyId") UUID companyId);

    /** Newest first — the first row is "the current one" for a shipment that has been
     *  re-issued after a cancellation. */
    @Query("select e from EwayBill e where e.shipmentId = :shipmentId and e.companyId = :companyId "
            + "order by e.createdAt desc")
    List<EwayBill> findAllByShipmentIdWithinCompany(@Param("shipmentId") UUID shipmentId,
                                                     @Param("companyId") UUID companyId);

    /** Batch form of {@link #findAllByShipmentIdWithinCompany} — one query for a whole
     *  page of shipments (e.g. a THC's shipment list) rather than one per row. Newest
     *  first per shipment, same as the single-id form; the caller picks the first
     *  non-cancelled (or simply first) row per {@code shipmentId}. */
    @Query("select e from EwayBill e where e.shipmentId in :shipmentIds and e.companyId = :companyId "
            + "order by e.createdAt desc")
    List<EwayBill> findAllByShipmentIdInWithinCompany(@Param("shipmentIds") Collection<UUID> shipmentIds,
                                                       @Param("companyId") UUID companyId);

    record BillRef(UUID companyId, UUID billId) {
    }

    /** Across companies: bills whose automatic retry is due. Never one whose shipment was cancelled. */
    @Query("select new com.courier.modules.ewaybill.domain.EwayBillRepository$BillRef(e.companyId, e.id) "
            + "from EwayBill e where e.nextRetryAt <= :now "
            + "and e.status in (com.courier.modules.ewaybill.domain.EwayBillStatus.FAILED, "
            + "com.courier.modules.ewaybill.domain.EwayBillStatus.PART_A_PENDING, "
            + "com.courier.modules.ewaybill.domain.EwayBillStatus.PART_B_PENDING) "
            + "and not exists (select s.id from Shipment s where s.id = e.shipmentId "
            + "and s.status = com.courier.modules.shipment.domain.ShipmentStatus.CANCELLED) "
            + "order by e.nextRetryAt asc")
    List<BillRef> findDueForRecovery(@Param("now") Instant now, Pageable page);

    /** Across companies with a GSP account enabled: bills whose validity ended before {@code before}. */
    @Query("select new com.courier.modules.ewaybill.domain.EwayBillRepository$BillRef(e.companyId, e.id) "
            + "from EwayBill e where e.validUntil < :before "
            + "and e.status in (com.courier.modules.ewaybill.domain.EwayBillStatus.GENERATED, "
            + "com.courier.modules.ewaybill.domain.EwayBillStatus.PART_A_GENERATED) "
            + "and exists (select c.id from CompanyEwayBillConfig c where c.companyId = e.companyId "
            + "and c.enabled = true) order by e.validUntil asc")
    List<BillRef> findPastValidity(@Param("before") Instant before, Pageable page);

    /** Invoices on the bill's shipment; only a shipment with one gets an automatic bill. */
    @Query("select count(i) from ShipmentInvoice i where i.shipmentId = :shipmentId and i.companyId = :companyId")
    long countInvoices(@Param("shipmentId") UUID shipmentId, @Param("companyId") UUID companyId);

    /** After a refused GSP login was corrected: everything it held up is due now. */
    @Modifying
    @Query("update versioned EwayBill e set e.nextRetryAt = :now, e.firstFailedAt = null, e.autoRetries = 0 "
            + "where e.companyId = :companyId "
            + "and e.status = com.courier.modules.ewaybill.domain.EwayBillStatus.FAILED "
            + "and e.lastAttemptOutcome in (com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.ACCOUNT, "
            + "com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNKNOWN)")
    int resumeAfterAccountFix(@Param("companyId") UUID companyId, @Param("now") Instant now);

    @Query("select e from EwayBill e where e.companyId = :companyId "
            + "and (:shipmentId is null or e.shipmentId = :shipmentId) "
            + "and (:status is null or e.status = :status) "
            + "order by e.createdAt desc")
    Page<EwayBill> search(@Param("companyId") UUID companyId, @Param("shipmentId") UUID shipmentId,
                          @Param("status") EwayBillStatus status, Pageable pageable);
}
