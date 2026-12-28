package com.courier.modules.districtfreight.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * A per-box CP branch's rate to one destination District, with the same ODA rule as District
 * Level Freight. At most one live row per CP + district (service-enforced).
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "cp_box_rates")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CpBoxRate extends CompanyOwnedEntity {

    public static final BigDecimal DEFAULT_ODA_CHARGE = new BigDecimal("250.0000");

    /** The columns are {@code DECIMAL(12,4)}. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999.9999");

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID branchId;

    /** The destination District. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "district_id", columnDefinition = "BINARY(16)", nullable = false)
    private UUID districtId;

    @Column(name = "rate_per_box", nullable = false, precision = 12, scale = 4)
    private BigDecimal ratePerBox;

    @Column(name = "oda_applicable", nullable = false)
    @Builder.Default
    private boolean odaApplicable = true;

    @Column(name = "oda_charge", nullable = false, precision = 12, scale = 4)
    @Builder.Default
    private BigDecimal odaCharge = DEFAULT_ODA_CHARGE;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    @Builder.Default
    private DistrictFreightStatus status = DistrictFreightStatus.ACTIVE;

    public boolean isActive() {
        return status == DistrictFreightStatus.ACTIVE;
    }

    public void activate() {
        this.status = DistrictFreightStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = DistrictFreightStatus.INACTIVE;
    }

    /** Rounds both amounts to the stored scale first, so a rate that would save as 0 is refused. */
    public void applyInvariants() {
        ratePerBox = toStoredScale(ratePerBox);
        odaCharge = toStoredScale(odaCharge);
        if (ratePerBox == null || ratePerBox.signum() <= 0) {
            throw new BusinessRuleException("Rate per box must be greater than zero.");
        }
        if (odaCharge == null || odaCharge.signum() < 0) {
            throw new BusinessRuleException("ODA charge cannot be negative.");
        }
        if (ratePerBox.compareTo(MAX_AMOUNT) > 0 || odaCharge.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("Rate per box and ODA charge cannot exceed " + MAX_AMOUNT + ".");
        }
    }

    private static BigDecimal toStoredScale(BigDecimal value) {
        return value == null ? null : value.setScale(4, RoundingMode.HALF_UP);
    }
}
