package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.provider.EwayBillProvider.ConnectionResult;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.application.provider.EwayBillSandboxPolicy;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillApiMode;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.gst.Gstin;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CompanyEwayBillConfigServiceImpl implements CompanyEwayBillConfigService {

    private static final String ENTITY = "CompanyEwayBillConfig";
    private static final String COMPANY_ADMIN_ONLY = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final CompanyEwayBillConfigRepository repository;
    private final AuditService auditService;
    private final EwayBillRepository billRepository;
    private final EwayBillProviderResolver providerResolver;
    private final EwayBillSandboxPolicy sandboxPolicy;
    private final PlatformTransactionManager transactionManager;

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
        CompanyEwayBillConfig config = find(id, companyId);
        String gstin = Gstin.normalize(command.gstin());
        if (gstin != null && !gstin.equals(config.getGstin())
                && repository.findByGstinWithinCompany(gstin, companyId).isPresent()) {
            throw new BusinessRuleException("E-Way Bill settings for GSTIN " + gstin + " already exist.");
        }
        return save(config, command, false);
    }

    /** Not transactional: no connection is held while the GSP answers. */
    @Override
    @PreAuthorize(COMPANY_ADMIN_ONLY)
    public ConnectionResult testConnection(UUID id) {
        UUID companyId = requireCompany();
        CompanyEwayBillConfig config = find(id, companyId);
        ConnectionResult result;
        try {
            result = providerResolver.forConnectionTest(config).testConnection();
        } catch (Exception e) {
            log.warn("E-Way Bill connection test of account {} failed: {}", id, e.getClass().getSimpleName());
            result = new ConnectionResult(true, false, "The GSP could not be reached.");
        }
        if (result.ok() && config.isBlocked()) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                CompanyEwayBillConfig current = find(id, companyId);
                current.setBlockedAt(null);
                current.setBlockedReason(null);
                repository.save(current);
                if (current.isEnabled()) {
                    billRepository.resumeAfterAccountFix(companyId, Instant.now());
                }
            });
        }
        return new ConnectionResult(result.supported(), result.ok(), withoutSecrets(result.message(), config));
    }

    private static String withoutSecrets(String message, CompanyEwayBillConfig config) {
        String safe = message;
        for (String secret : new String[]{config.getApiPassword(), config.getClientSecret()}) {
            if (safe != null && secret != null && !secret.isBlank()) {
                safe = safe.replace(secret, "***");
            }
        }
        return safe;
    }

    private CompanyEwayBillConfig find(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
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
        boolean wasUsable = !created && config.isEnabled() && !config.isBlocked();
        config.setEnabled(command.enabled());
        config.setBlockedAt(null);
        config.setBlockedReason(null);
        config.applyInvariants();
        if (config.isEnabled() && sandboxPolicy.refuses(config.getMode() == EwayBillApiMode.PRODUCTION)) {
            throw new BusinessRuleException(EwayBillSandboxPolicy.REFUSAL);
        }
        CompanyEwayBillConfig saved = repository.save(config);
        if (!wasUsable && saved.isEnabled()) {
            // What a refused login, or no account at all, held up can go now.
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
