package com.courier.modules.crossing.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface HubOutScanRepository extends JpaRepository<HubOutScan, UUID> {


    /** Each row is {@code [shipmentId (UUID), packageNo (Integer)]}. */
    @Query("select h.shipmentId, h.packageNo from HubOutScan h "
            + "where h.companyId = :companyId and h.manifestId = :manifestId and h.shipmentId in :shipmentIds")
    List<Object[]> findScannedPackages(@Param("companyId") UUID companyId, @Param("manifestId") UUID manifestId,
                                       @Param("shipmentIds") List<UUID> shipmentIds);

    boolean existsByCompanyIdAndManifestIdAndShipmentIdAndPackageNo(UUID companyId, UUID manifestId,
                                                                   UUID shipmentId, int packageNo);

    @Query("select count(distinct h.shipmentId) from HubOutScan h "
            + "where h.companyId = :companyId and h.manifestId = :manifestId")
    long countShipments(@Param("companyId") UUID companyId, @Param("manifestId") UUID manifestId);
}
