package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.domain.EwayBillConsignor;
import com.courier.modules.ewaybill.domain.EwayBillConsignorRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.gst.Gstin;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EwayBillConsignorServiceImpl implements EwayBillConsignorService {

    private static final String ENTITY = "EwayBillConsignor";
    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final EwayBillConsignorRepository repository;
    private final AuditService auditService;

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public List<EwayBillConsignor> list() {
        return repository.findAllWithinCompany(requireCompany());
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public EwayBillConsignor create(Command command) {
        requireFree(command.gstin(), requireCompany(), null);
        return save(new EwayBillConsignor(), command);
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public EwayBillConsignor update(UUID id, Command command) {
        UUID companyId = requireCompany();
        EwayBillConsignor consignor = repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        requireFree(command.gstin(), companyId, id);
        return save(consignor, command);
    }

    @Override
    @Transactional
    public void markEInvoice(UUID companyId, String gstin, String name) {
        String normalized = Gstin.normalize(gstin);
        if (normalized == null || Gstin.isUnregistered(normalized)) {
            return;
        }
        EwayBillConsignor consignor = repository.findByGstinWithinCompany(normalized, companyId).orElseGet(() -> {
            EwayBillConsignor added = new EwayBillConsignor();
            added.setGstin(normalized);
            added.setName(name == null || name.isBlank() ? normalized : name);
            return added;
        });
        if (consignor.isEInvoiceEnabled()) {
            return;
        }
        consignor.setEInvoiceEnabled(true);
        consignor.applyInvariants();
        audit(repository.save(consignor));
    }

    private void requireFree(String rawGstin, UUID companyId, UUID ownId) {
        String gstin = Gstin.normalize(rawGstin);
        if (gstin == null) {
            return;
        }
        repository.findByGstinWithinCompany(gstin, companyId)
                .filter(found -> !found.getId().equals(ownId))
                .ifPresent(found -> {
                    throw new BusinessRuleException("GSTIN " + gstin + " is already on the list.");
                });
    }

    private EwayBillConsignor save(EwayBillConsignor consignor, Command command) {
        consignor.setGstin(command.gstin());
        consignor.setName(command.name());
        consignor.setAuthorised(command.authorised());
        consignor.setAuthorisedOn(command.authorisedOn());
        consignor.setAuthorisedNote(command.authorisedNote());
        consignor.setEInvoiceEnabled(command.eInvoiceEnabled());
        consignor.applyInvariants();
        EwayBillConsignor saved = repository.save(consignor);
        audit(saved);
        return saved;
    }

    private void audit(EwayBillConsignor saved) {
        Map<String, Object> details = new HashMap<>();
        details.put("gstin", saved.getGstin());
        details.put("authorised", saved.isAuthorised());
        details.put("authorisedOn", String.valueOf(saved.getAuthorisedOn()));
        details.put("eInvoiceEnabled", saved.isEInvoiceEnabled());
        auditService.record(AuditAction.EWAY_BILL_CONSIGNOR_UPDATED, ENTITY, saved.getId(), details);
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. This list belongs to a company, so this must be performed by "
                        + "a user of that company."));
    }
}
