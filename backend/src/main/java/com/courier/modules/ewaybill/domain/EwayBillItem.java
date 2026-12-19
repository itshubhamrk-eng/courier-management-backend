package com.courier.modules.ewaybill.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.gst.QuantityUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One goods line of an {@link EwayBill}, snapshotted from the shipment's items when the
 * bill's Part-A data is set (V187). Never re-read from {@code shipment_items}: a later
 * shipment edit must not rewrite what an issued E-Way Bill declared.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "eway_bill_items",
        indexes = @Index(name = "idx_eway_bill_items_bill", columnList = "company_id, eway_bill_id, line_number"))
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class EwayBillItem extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "eway_bill_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID ewayBillId;

    @Column(name = "line_number", nullable = false)
    private int lineNumber;

    @Column(name = "product_name", nullable = false, length = 150)
    private String productName;

    @Column(name = "hsn_code", length = 8)
    private String hsnCode;

    @Column(name = "quantity", precision = 15, scale = 3)
    private BigDecimal quantity;

    @Enumerated(EnumType.STRING)
    @Column(name = "quantity_unit", length = 3)
    private QuantityUnit quantityUnit;

    @Column(name = "taxable_value", precision = 19, scale = 4)
    private BigDecimal taxableValue;

    @Column(name = "cgst_rate", precision = 7, scale = 3)
    private BigDecimal cgstRate;

    @Column(name = "sgst_rate", precision = 7, scale = 3)
    private BigDecimal sgstRate;

    @Column(name = "igst_rate", precision = 7, scale = 3)
    private BigDecimal igstRate;

    @Column(name = "cess_rate", precision = 7, scale = 3)
    private BigDecimal cessRate;
}
