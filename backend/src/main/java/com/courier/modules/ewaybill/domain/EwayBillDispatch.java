package com.courier.modules.ewaybill.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** A dispatched vehicle not yet written onto its shipments' bills (V196). Deleted once it is. */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "eway_bill_dispatches")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class EwayBillDispatch extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "from_branch_id", columnDefinition = "BINARY(16)", updatable = false)
    private UUID fromBranchId;

    @Column(name = "vehicle_number", length = 50, updatable = false)
    private String vehicleNumber;

    @Column(name = "transport_mode", length = 30, updatable = false)
    private String transportMode;

    @Column(name = "shipment_ids", columnDefinition = "MEDIUMTEXT", nullable = false, updatable = false)
    private String shipmentIds;

    public static String join(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(","));
    }

    public List<UUID> shipments() {
        return Arrays.stream(shipmentIds.split(",")).map(UUID::fromString).toList();
    }
}
