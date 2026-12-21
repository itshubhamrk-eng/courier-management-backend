package com.courier.modules.ewaybill.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.gst.Gstin;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;

import java.time.LocalDate;

/**
 * A registered customer whose goods the company carries (V194), and whether that customer has
 * authorised the company to raise Part-A for them. A customer who issues e-invoices must make
 * the bill for a tax invoice from the e-invoice: the government refuses any other.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(
        name = "eway_bill_consignors",
        uniqueConstraints = @UniqueConstraint(name = "uk_eway_bill_consignors_gstin",
                columnNames = {"company_id", "gstin"}))
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class EwayBillConsignor extends CompanyOwnedEntity {

    @Column(name = "gstin", nullable = false, length = 15)
    private String gstin;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "authorised", nullable = false)
    private boolean authorised = false;

    @Column(name = "authorised_on")
    private LocalDate authorisedOn;

    @Column(name = "authorised_note", length = 500)
    private String authorisedNote;

    @Column(name = "e_invoice_enabled", nullable = false)
    private boolean eInvoiceEnabled = false;

    public void applyInvariants() {
        this.gstin = Gstin.normalize(gstin);
        if (!Gstin.isValid(gstin)) {
            throw new BusinessRuleException("A valid 15-character GSTIN is required.");
        }
        this.name = name == null || name.isBlank() ? null : name.trim();
        if (name == null) {
            throw new BusinessRuleException("Customer name is required.");
        }
        this.authorisedNote = authorisedNote == null || authorisedNote.isBlank() ? null : authorisedNote.trim();
        if (authorised && authorisedOn == null) {
            throw new BusinessRuleException("Enter the date the customer authorised you.");
        }
    }
}
