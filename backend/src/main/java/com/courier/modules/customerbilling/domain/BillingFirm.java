package com.courier.modules.customerbilling.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * An extra legal firm (own name and GSTIN) a company issues TBB invoices under. The Company
 * Profile itself is the default firm and is not stored here. Each firm numbers its invoices in
 * its own series, {@code <invoicePrefix>yymm-0001}.
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "billing_firms")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class BillingFirm extends CompanyOwnedEntity {

    /** The Company Profile's own series; no extra firm may use it. */
    public static final String DEFAULT_PREFIX = "BI";

    private static final Pattern GSTIN_PATTERN =
            Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern PREFIX_PATTERN = Pattern.compile("^[A-Z0-9]{2,6}$");

    @Column(name = "firm_name", nullable = false, length = 200)
    private String firmName;

    @Column(name = "gst_number", length = 15)
    private String gstNumber;

    @Column(name = "address", length = 500)
    private String address;

    @Column(name = "mobile", length = 20)
    private String mobile;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "invoice_prefix", nullable = false, length = 6)
    private String invoicePrefix;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    public BillingFirm(String firmName, String gstNumber, String address, String mobile, String email, String invoicePrefix) {
        update(firmName, gstNumber, address, mobile, email, invoicePrefix, true);
    }

    /** Validates and applies every editable field. */
    public void update(String firmName, String gstNumber, String address, String mobile, String email,
                       String invoicePrefix, boolean active) {
        String name = trim(firmName);
        if (name == null) {
            throw new BusinessRuleException("Firm name is required.");
        }
        if (name.length() > 200) {
            throw new BusinessRuleException("Firm name must be at most 200 characters.");
        }
        String gst = trim(gstNumber);
        if (gst != null) {
            gst = gst.toUpperCase(Locale.ROOT);
            if (!GSTIN_PATTERN.matcher(gst).matches()) {
                throw new BusinessRuleException("GSTIN must be a valid 15-character GST number, e.g. 27ABCDE1234F1Z5.");
            }
        }
        String prefix = normalisePrefix(invoicePrefix);
        String addr = trim(address);
        if (addr != null && addr.length() > 500) {
            throw new BusinessRuleException("Address must be at most 500 characters.");
        }
        String mob = trim(mobile);
        if (mob != null && mob.length() > 20) {
            throw new BusinessRuleException("Mobile must be at most 20 characters.");
        }
        String mail = trim(email);
        if (mail != null && (mail.length() > 255 || !mail.contains("@"))) {
            throw new BusinessRuleException("E-mail is not valid.");
        }
        this.firmName = name;
        this.gstNumber = gst;
        this.address = addr;
        this.mobile = mob;
        this.email = mail;
        this.invoicePrefix = prefix;
        this.active = active;
    }

    /** Upper-cases and checks an invoice prefix: 2–6 letters/digits, not the default {@code BI}. */
    public static String normalisePrefix(String raw) {
        String p = trim(raw);
        if (p == null) {
            throw new BusinessRuleException("Invoice prefix is required.");
        }
        p = p.toUpperCase(Locale.ROOT);
        if (!PREFIX_PATTERN.matcher(p).matches()) {
            throw new BusinessRuleException("Invoice prefix must be 2 to 6 letters or digits.");
        }
        if (DEFAULT_PREFIX.equals(p)) {
            throw new BusinessRuleException("Invoice prefix BI is used by the Company Profile's own invoices. Choose another.");
        }
        return p;
    }

    /** Phone / e-mail line printed under the firm on its invoices. */
    public String contactLine() {
        String c = mobile == null ? "" : mobile;
        if (email != null) {
            c = c.isEmpty() ? email : c + " | " + email;
        }
        return c.isEmpty() ? null : c;
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
