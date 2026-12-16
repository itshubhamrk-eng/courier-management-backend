package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * A shipment left short at an In Scan (not every package scanned, or reported missing): the row
 * behind the Short Shipment Report. Open while {@code receivedAt} is null; a later In Scan of the
 * shipment closes it. Written by {@code ShipmentShortageRecorder}; V181 backfilled older shortages
 * from their auto-raised tickets.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "shipment_shortages",
        indexes = {@Index(name = "idx_shipment_shortages_reported", columnList = "company_id, reported_at"),
                   @Index(name = "idx_shipment_shortages_shipment", columnList = "company_id, shipment_id")})
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentShortage extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "tracking_number", nullable = false, length = 50, updatable = false)
    private String trackingNumber;

    @Column(name = "shipment_number", length = 50, updatable = false)
    private String shipmentNumber;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "manifest_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID manifestId;

    @Column(name = "manifest_number", length = 50)
    private String manifestNumber;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "receiving_branch_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID receivingBranchId;

    @Column(name = "packages_scanned")
    private Integer packagesScanned;

    @Column(name = "packages_total")
    private Integer packagesTotal;

    @Column(name = "ticket_number", length = 20)
    private String ticketNumber;

    @Column(name = "reported_at", nullable = false)
    private Instant reportedAt;

    @Column(name = "received_at")
    private Instant receivedAt;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "received_branch_id", columnDefinition = "BINARY(16)")
    private UUID receivedBranchId;
}
