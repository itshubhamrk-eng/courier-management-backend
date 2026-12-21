package com.courier.modules.ewaybill.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.gst.Gstin;
import com.courier.shared.security.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;

/**
 * A company's E-Way Bill GSP account for one of its GSTINs (V189). Secrets are encrypted at
 * rest exactly as {@code CompanyRazorpayConfig} encrypts its key secrets, and never leave the
 * server. Phase 1 only stores this; the per-tenant provider that uses it comes in Phase 2.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(
        name = "company_ewaybill_config",
        uniqueConstraints = @UniqueConstraint(name = "uk_company_ewaybill_config_gstin",
                columnNames = {"company_id", "gstin"}))
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class CompanyEwayBillConfig extends CompanyOwnedEntity {

    @Column(name = "gstin", nullable = false, length = 15)
    private String gstin;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode", nullable = false, length = 12)
    private EwayBillApiMode mode = EwayBillApiMode.SANDBOX;

    @Column(name = "gsp_provider", length = 50)
    private String gspProvider;

    /** The company's own transporter id (TRANSIN, or its GSTIN) for Part-B. */
    @Column(name = "transporter_id", length = 15)
    private String transporterId;

    @Column(name = "api_username", length = 100)
    private String apiUsername;

    /** Encrypted at rest; never logged, never returned to a client. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "api_password_encrypted", length = 1000)
    private String apiPassword;

    @Column(name = "client_id", length = 255)
    private String clientId;

    /** Encrypted at rest; never logged, never returned to a client. */
    @Convert(converter = EncryptedStringConverter.class)
    @Column(name = "client_secret_encrypted", length = 1000)
    private String clientSecret;

    @Column(name = "remarks", length = 500)
    private String remarks;

    /** The GSP refused this account's login. No calls are made until the account is saved again. */
    @Column(name = "blocked_at")
    private java.time.Instant blockedAt;

    @Column(name = "blocked_reason", length = 500)
    private String blockedReason;

    public boolean isBlocked() {
        return blockedAt != null;
    }

    public boolean hasApiPassword() {
        return apiPassword != null && !apiPassword.isBlank();
    }

    public boolean hasClientSecret() {
        return clientSecret != null && !clientSecret.isBlank();
    }

    public void applyInvariants() {
        this.gstin = Gstin.normalize(gstin);
        if (gstin == null || !Gstin.isValid(gstin)) {
            throw new BusinessRuleException("A valid 15-character GSTIN is required.");
        }
        this.transporterId = transporterId == null || transporterId.isBlank() ? null
                : transporterId.trim().toUpperCase(java.util.Locale.ROOT);
        if (transporterId != null && !transporterId.matches("^[0-9A-Z]{15}$")) {
            throw new BusinessRuleException("Transporter id must be 15 letters or digits (a TRANSIN or GSTIN).");
        }
        if (mode == null) {
            this.mode = EwayBillApiMode.SANDBOX;
        }
        if (enabled && (apiUsername == null || apiUsername.isBlank() || !hasApiPassword())) {
            throw new BusinessRuleException("An API username and password are required to enable E-Way Bill for "
                    + gstin + ".");
        }
    }
}
