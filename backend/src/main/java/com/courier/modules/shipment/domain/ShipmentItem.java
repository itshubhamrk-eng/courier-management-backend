package com.courier.modules.shipment.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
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

import com.courier.shared.gst.HsnCode;
import com.courier.shared.gst.QuantityUnit;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One packed item of a shipment. Company-owned in its own right and queried by
 * {@code shipmentId}, not a JPA {@code @OneToMany} — the same treatment
 * {@code customer.domain.CustomerAddress} gives its parent.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "shipment_items",
        indexes = @Index(name = "idx_shipment_items_shipment", columnList = "company_id, shipment_id"))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentItem extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    /** Which of the shipment's invoices ({@link ShipmentInvoice}) this line is on; null when
     *  the shipment has none, or the line was never tied to one. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "invoice_id", columnDefinition = "BINARY(16)")
    private UUID invoiceId;

    @Column(name = "item_name", nullable = false, length = 150)
    private String itemName;

    /** HSN (goods) or SAC code, 4/6/8 digits. Needed for an E-Way Bill this system makes. */
    @Column(name = "hsn_code", length = 8)
    private String hsnCode;

    @Column(name = "quantity", nullable = false)
    @Builder.Default
    private Integer quantity = 1;

    @Enumerated(EnumType.STRING)
    @Column(name = "quantity_unit", length = 3)
    private QuantityUnit quantityUnit;

    @Column(name = "weight", nullable = false, precision = 12, scale = 3)
    private BigDecimal weight;

    @Column(name = "length_cm", precision = 10, scale = 2)
    private BigDecimal lengthCm;

    @Column(name = "width_cm", precision = 10, scale = 2)
    private BigDecimal widthCm;

    @Column(name = "height_cm", precision = 10, scale = 2)
    private BigDecimal heightCm;

    @Column(name = "declared_value", precision = 19, scale = 4)
    private BigDecimal declaredValue;

    /** Value the tax is charged on, as on the consignor's invoice line. */
    @Column(name = "taxable_value", precision = 19, scale = 4)
    private BigDecimal taxableValue;

    /** Percent, e.g. 9.000. CGST + SGST for an intra-state supply, IGST for inter-state. */
    @Column(name = "cgst_rate", precision = 7, scale = 3)
    private BigDecimal cgstRate;

    @Column(name = "sgst_rate", precision = 7, scale = 3)
    private BigDecimal sgstRate;

    @Column(name = "igst_rate", precision = 7, scale = 3)
    private BigDecimal igstRate;

    @Column(name = "cess_rate", precision = 7, scale = 3)
    private BigDecimal cessRate;

    @Column(name = "fragile", nullable = false)
    @Builder.Default
    private boolean fragile = false;

    @Column(name = "dangerous_goods", nullable = false)
    @Builder.Default
    private boolean dangerousGoods = false;

    public void applyInvariants() {
        this.itemName = itemName == null ? null : itemName.trim();
        if (itemName == null || itemName.isBlank()) {
            throw new BusinessRuleException("An item needs a name.");
        }
        if (quantity == null || quantity < 1) {
            this.quantity = 1;
        }
        if (weight == null || weight.signum() <= 0) {
            throw new BusinessRuleException("Item '%s' must have a weight greater than zero."
                    .formatted(itemName));
        }
        requirePositiveIfPresent(lengthCm, "Length");
        requirePositiveIfPresent(widthCm, "Width");
        requirePositiveIfPresent(heightCm, "Height");
        if (declaredValue != null && declaredValue.signum() < 0) {
            throw new BusinessRuleException("Item '%s' declared value cannot be negative."
                    .formatted(itemName));
        }
        this.hsnCode = HsnCode.normalize(hsnCode);
        if (hsnCode != null && !HsnCode.isValid(hsnCode)) {
            throw new BusinessRuleException("Item '%s' HSN code must be 4, 6 or 8 digits."
                    .formatted(itemName));
        }
        if (taxableValue != null && taxableValue.signum() < 0) {
            throw new BusinessRuleException("Item '%s' taxable value cannot be negative."
                    .formatted(itemName));
        }
        requireRate(cgstRate, "CGST", 100);
        requireRate(sgstRate, "SGST", 100);
        requireRate(igstRate, "IGST", 100);
        requireRate(cessRate, "Cess", 1000);
        if (igstRate != null && igstRate.signum() > 0
                && ((cgstRate != null && cgstRate.signum() > 0) || (sgstRate != null && sgstRate.signum() > 0))) {
            throw new BusinessRuleException("Item '%s' cannot carry IGST together with CGST/SGST."
                    .formatted(itemName));
        }
    }

    private void requireRate(BigDecimal rate, String label, int max) {
        if (rate != null && (rate.signum() < 0 || rate.compareTo(BigDecimal.valueOf(max)) > 0)) {
            throw new BusinessRuleException("Item '%s' %s rate must be between 0 and %d%%."
                    .formatted(itemName, label, max));
        }
    }

    private static void requirePositiveIfPresent(BigDecimal value, String label) {
        if (value != null && value.signum() <= 0) {
            throw new BusinessRuleException("%s must be greater than zero.".formatted(label));
        }
    }
}
