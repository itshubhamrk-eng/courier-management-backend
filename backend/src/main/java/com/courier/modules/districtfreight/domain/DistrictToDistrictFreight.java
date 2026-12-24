package com.courier.modules.districtfreight.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * One district-to-district rate row: From District + Destination District or State (both global
 * masters), with the same six slabs and ODA charge as {@link DistrictLevelFreight}.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(
        name = "district_to_district_freight",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_d2d_district",
                        columnNames = {"company_id", "from_district_id", "to_district_id"}),
                @UniqueConstraint(name = "uk_d2d_state",
                        columnNames = {"company_id", "from_district_id", "to_state_id"})
        },
        indexes = {
                @Index(name = "idx_d2d_from", columnList = "company_id, from_district_id"),
                @Index(name = "idx_d2d_to_district", columnList = "company_id, to_district_id"),
                @Index(name = "idx_d2d_to_state", columnList = "company_id, to_state_id"),
                @Index(name = "idx_d2d_status", columnList = "company_id, status")
        })
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class DistrictToDistrictFreight extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "from_district_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID fromDistrictId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "to_district_id", columnDefinition = "BINARY(16)")
    private UUID toDistrictId;

    /** State-level rate: set INSTEAD of {@link #toDistrictId} (exactly one of the two). */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "to_state_id", columnDefinition = "BINARY(16)")
    private UUID toStateId;

    @Column(name = "rate_1_to_15", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate1To15;

    @Column(name = "rate_16_to_50", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate16To50;

    @Column(name = "rate_51_to_100", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate51To100;

    @Column(name = "rate_101_to_1000", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate101To1000;

    @Column(name = "rate_1001_to_1500", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate1001To1500;

    @Column(name = "rate_1501_to_2000", nullable = false, precision = 19, scale = 4)
    private BigDecimal rate1501To2000;

    @Column(name = "oda_applicable", nullable = false)
    private boolean odaApplicable = true;

    @Column(name = "oda_charge", nullable = false, precision = 19, scale = 4)
    private BigDecimal odaCharge = new BigDecimal("250.0000");

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private DistrictFreightStatus status = DistrictFreightStatus.ACTIVE;

    // ---------------------------------------------------------------- behaviour

    public boolean isStateLevel() {
        return toStateId != null;
    }

    public DistrictFreightLevel level() {
        return isStateLevel() ? DistrictFreightLevel.STATE : DistrictFreightLevel.DISTRICT;
    }

    public Optional<DistrictLevelFreight.SlabMatch> matchWeightSlab(BigDecimal completeWeightKg) {
        return WeightSlabs.match(completeWeightKg, rate1To15, rate16To50, rate51To100,
                rate101To1000, rate1001To1500, rate1501To2000);
    }
}
