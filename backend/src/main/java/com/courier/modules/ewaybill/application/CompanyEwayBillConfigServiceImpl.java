package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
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

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CompanyEwayBillConfigServiceImpl implements CompanyEwayBillConfigService {

    private static final String ENTITY = "CompanyEwayBillConfig";
    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final CompanyEwayBillConfigRepository repository;
    private final AuditService auditService;
    private final EwayBillRepository billRepository;

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public List<CompanyEwayBillConfig> list() {
        return repository.findAllWithinCompany(requireCompany());
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public CompanyEwayBillConfig create(Command command) {
        UUID companyId = requireCompany();
        String gstin = Gstin.normalize(command.gstin());
        if (gstin != null && repository.findByGstinWithinCompany(gstin, companyId).isPresent()) {
            throw new BusinessRuleException("E-Way Bill settings for GSTIN " + gstin + " already exist.");
        }
        CompanyEwayBillConfig config = new CompanyEwayBillConfig();
        return save(config, command, true);
    }

    @Override
    @Transactional
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public CompanyEwayBillConfig update(UUID id, Command command) {
        UUID companyId = requireCompany();
        CompanyEwayBillConfig config = repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        String gstin = Gstin.normalize(command.gstin());
        if (gstin != null && !gstin.equals(config.getGstin())
                && repository.findByGstinWithinCompany(gstin, companyId).isPresent()) {
            throw new BusinessRuleException("E-Way Bill settings for GSTIN " + gstin + " already exist.");
        }
        return save(config, command, false);
    }

    private CompanyEwayBillConfig save(CompanyEwayBillConfig config, Command command, boolean created) {
        config.setGstin(command.gstin());
        config.setMode(command.mode());
        config.setGspProvider(trimToNull(command.gspProvider()));
        config.setTransporterId(command.transporterId());
        config.setApiUsername(trimToNull(command.apiUsername()));
        if (command.hasNewApiPassword()) {
            config.setApiPassword(command.apiPassword().trim());
        }
        config.setClientId(trimToNull(command.clientId()));
        if (command.hasNewClientSecret()) {
            config.setClientSecret(command.clientSecret().trim());
        }
        config.setRemarks(trimToNull(command.remarks()));
        config.setEnabled(command.enabled());
        boolean wasBlocked = config.isBlocked();
        config.setBlockedAt(null);
        config.setBlockedReason(null);
        config.applyInvariants();
        CompanyEwayBillConfig saved = repository.save(config);
        if (wasBlocked && saved.isEnabled()) {
            billRepository.resumeAfterAccountFix(requireCompany(), Instant.now());
        }

        Map<String, Object> details = new HashMap<>();
        details.put("gstin", saved.getGstin());
        details.put("enabled", saved.isEnabled());
        details.put("mode", saved.getMode().name());
        details.put("created", created);
        details.put("passwordRotated", command.hasNewApiPassword());
        details.put("clientSecretRotated", command.hasNewClientSecret());
        auditService.record(AuditAction.COMPANY_EWAYBILL_CONFIG_UPDATED, ENTITY, saved.getId(), details);
        return saved;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. E-Way Bill settings belong to a company, so this "
                        + "must be performed by a user of that company."));
    }
}
