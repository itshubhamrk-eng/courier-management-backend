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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One consignor invoice a shipment carries (V183). Queried by {@code shipmentId}, like
 * {@link ShipmentItem}. {@code Shipment.invoiceNumber} stays the display text built from
 * these rows; this is the structured source an E-Way Bill is raised against, one bill per
 * invoice.
 *
 * <p>{@code documentType} is kept as the name of {@code ewaybill.domain.EwayBillDocumentType}
 * (a plain string here so the shipment domain does not depend on the E-Way Bill module's
 * domain); {@code ShipmentServiceImpl} validates it.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "shipment_invoices",
        indexes = @Index(name = "idx_shipment_invoices_shipment", columnList = "company_id, shipment_id"))
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class ShipmentInvoice extends CompanyOwnedEntity {

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "shipment_id", columnDefinition = "BINARY(16)", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "invoice_number", nullable = false, length = 50)
    private String invoiceNumber;

    @Column(name = "invoice_date")
    private LocalDate invoiceDate;

    @Column(name = "invoice_value", precision = 19, scale = 4)
    private BigDecimal invoiceValue;

    @Column(name = "document_type", nullable = false, length = 20)
    @Builder.Default
    private String documentType = "INVOICE";

    @Column(name = "sort_order", nullable = false)
    @Builder.Default
    private int sortOrder = 0;

    public void applyInvariants() {
        this.invoiceNumber = invoiceNumber == null ? null : invoiceNumber.trim();
        if (invoiceNumber == null || invoiceNumber.isEmpty()) {
            throw new BusinessRuleException("An invoice needs an invoice number.");
        }
        if (invoiceValue != null && invoiceValue.signum() < 0) {
            throw new BusinessRuleException("Invoice %s value cannot be negative.".formatted(invoiceNumber));
        }
        if (invoiceDate != null && invoiceDate.isAfter(LocalDate.now().plusDays(1))) {
            throw new BusinessRuleException("Invoice %s date cannot be in the future.".formatted(invoiceNumber));
        }
        if (documentType == null || documentType.isBlank()) {
            this.documentType = "INVOICE";
        }
    }
}
