package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.BillingFirm;
import com.courier.modules.customerbilling.domain.BillingFirmRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The extra legal firms a company issues TBB invoices under (the Company Profile is the default
 * and is not listed). Anyone who can read billing can list them, to pick one when generating an
 * invoice; only {@code COMPANY_ADMIN} adds or edits them. Firms are never deleted — deactivate one
 * instead, so its invoices and number series stay intact.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingFirmService {

    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    /** Firm fields as entered; {@code active} null keeps the current value (true for a new firm). */
    public record FirmInput(String firmName, String gstNumber, String address, String mobile, String email,
                            String invoicePrefix, Boolean active) {
    }

    private final BillingFirmRepository firms;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN + " or hasAuthority('CUSTOMER_BILLING_READ')")
    public List<BillingFirm> list() {
        return firms.findAllForCompany(requireCompany());
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public BillingFirm create(FirmInput in) {
        UUID company = requireCompany();
        BillingFirm firm = new BillingFirm(in.firmName(), in.gstNumber(), in.address(), in.mobile(), in.email(), in.invoicePrefix());
        if (in.active() != null && !in.active()) {
            firm.update(in.firmName(), in.gstNumber(), in.address(), in.mobile(), in.email(), in.invoicePrefix(), false);
        }
        requireFreePrefix(company, firm.getInvoicePrefix(), null);
        BillingFirm saved = firms.save(firm);
        log.info("Billing firm {} ({}) added to company {}", saved.getFirmName(), saved.getInvoicePrefix(), company);
        auditService.record(AuditAction.BILLING_FIRM_CREATED, "BillingFirm", saved.getId(),
                Map.of("firmName", saved.getFirmName(), "prefix", saved.getInvoicePrefix()));
        return saved;
    }

    @Transactional
    @PreAuthorize(ADMIN)
    public BillingFirm update(UUID id, FirmInput in) {
        UUID company = requireCompany();
        BillingFirm firm = firms.findOne(id, company)
                .orElseThrow(() -> new ResourceNotFoundException("BillingFirm", id));
        firm.update(in.firmName(), in.gstNumber(), in.address(), in.mobile(), in.email(), in.invoicePrefix(),
                in.active() == null ? firm.isActive() : in.active());
        requireFreePrefix(company, firm.getInvoicePrefix(), id);
        log.info("Billing firm {} ({}) updated in company {}", firm.getFirmName(), firm.getInvoicePrefix(), company);
        auditService.record(AuditAction.BILLING_FIRM_UPDATED, "BillingFirm", id,
                Map.of("firmName", firm.getFirmName(), "prefix", firm.getInvoicePrefix(), "active", firm.isActive()));
        return firm;
    }

    private void requireFreePrefix(UUID company, String prefix, UUID exclude) {
        if (firms.countPrefix(TimeOrderedUuid.toBytes(company), prefix,
                exclude == null ? null : TimeOrderedUuid.toBytes(exclude)) > 0) {
            throw new BusinessRuleException("Invoice prefix " + prefix + " is already used by another firm.");
        }
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Billing firms belong to a company."));
    }
}
