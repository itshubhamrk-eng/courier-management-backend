package com.courier.modules.ewaybill.application.provider;

import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.shared.gst.Gstin;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Picks the provider for one E-Way Bill call. Replaces the single deployment-wide provider.
 *
 * <ol>
 *   <li>The company's enabled GSP accounts ({@code company_ewaybill_config}): the one whose
 *       GSTIN is the consignor's, else the consignee's, else the only enabled one.</li>
 *   <li>No enabled account: the deployment's own provider ({@code app.ewaybill.gsp.*},
 *       {@code UnconfiguredEwayBillProvider} when that is off).</li>
 *   <li>Several enabled accounts and none matches either party: a provider that refuses,
 *       saying so, rather than guessing which GSTIN files the bill.</li>
 * </ol>
 *
 * Built providers are cached per account and version, so a saved change takes effect on
 * the next call. Must run with the company bound ({@code CompanyContext}).
 */
@Slf4j
@Component
public class EwayBillProviderResolver {

    private final CompanyEwayBillConfigRepository configRepository;
    private final EwayBillProvider deploymentProvider;
    private final Map<String, EwayBillProviderFactory> factories;
    private final EwayBillSandboxPolicy sandboxPolicy;
    private final Map<String, EwayBillProvider> cache = new ConcurrentHashMap<>();

    public EwayBillProviderResolver(CompanyEwayBillConfigRepository configRepository,
                                    EwayBillProvider deploymentProvider,
                                    List<EwayBillProviderFactory> factories, EwayBillSandboxPolicy sandboxPolicy) {
        this.sandboxPolicy = sandboxPolicy;
        this.configRepository = configRepository;
        this.deploymentProvider = deploymentProvider;
        this.factories = factories.stream().collect(Collectors.toMap(
                f -> f.gspProvider().toUpperCase(Locale.ROOT), Function.identity()));
    }

    /**
     * @param account the account used, null when the deployment provider (or a refusal) is used
     */
    public record Resolved(EwayBillProvider provider, GspAccount account) {
        public String gstin() {
            return account == null ? null : account.gstin();
        }

        public String transporterId() {
            return account == null ? null : account.transporterId();
        }
    }

    /**
     * True when nothing could ever answer a call for this company: no enabled GSP account and
     * no deployment provider. An account that is enabled but unusable is not this case; its
     * calls are refused with the reason, so someone fixes it.
     */
    public boolean hasNoProvider(UUID companyId) {
        return deploymentProvider instanceof UnconfiguredEwayBillProvider
                && configRepository.findAllWithinCompany(companyId).stream()
                        .noneMatch(CompanyEwayBillConfig::isEnabled);
    }

    /** True when the company has an enabled GSP account of its own, blocked or not: bills are made automatically. */
    public boolean hasEnabledAccount(UUID companyId) {
        return configRepository.findAllWithinCompany(companyId).stream().anyMatch(CompanyEwayBillConfig::isEnabled);
    }

    public Resolved resolve(UUID companyId, String consignorGstin, String consigneeGstin) {
        List<CompanyEwayBillConfig> enabled = configRepository.findAllWithinCompany(companyId).stream()
                .filter(CompanyEwayBillConfig::isEnabled).toList();
        if (enabled.isEmpty()) {
            return new Resolved(deploymentProvider, null);
        }
        String consignor = Gstin.normalize(consignorGstin);
        String consignee = Gstin.normalize(consigneeGstin);
        CompanyEwayBillConfig chosen = enabled.stream().filter(c -> c.getGstin().equals(consignor)).findFirst()
                .or(() -> enabled.stream().filter(c -> c.getGstin().equals(consignee)).findFirst())
                .orElse(enabled.size() == 1 ? enabled.get(0) : null);
        if (chosen == null) {
            return new Resolved(new UnconfiguredEwayBillProvider("This company has " + enabled.size()
                    + " E-Way Bill GSP accounts and none is for the consignor's or consignee's GSTIN, so it is not "
                    + "clear which one files this bill. Add the GSTIN to the bill, or keep one account enabled."), null);
        }
        GspAccount account = toAccount(chosen);
        if (chosen.isBlocked()) {
            return new Resolved(new BlockedEwayBillProvider(chosen.getBlockedReason()), account);
        }
        return new Resolved(providerFor(account), account);
    }

    /**
     * Stops every further call on an account whose login was refused, until it is saved again.
     *
     * @return false when the account was saved since the refused call: the refusal says nothing about it
     */
    public boolean block(GspAccount account, String reason) {
        CompanyEwayBillConfig config = configRepository.findByIdWithinCompany(account.configId(), account.companyId())
                .orElse(null);
        if (config == null || config.isBlocked()) {
            return true;
        }
        if (!java.util.Objects.equals(config.getVersion(), account.configVersion())) {
            return false;
        }
        config.setBlockedAt(java.time.Instant.now());
        config.setBlockedReason(reason == null || reason.length() <= 500 ? reason : reason.substring(0, 500));
        try {
            configRepository.save(config);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            return false;
        }
        log.error("E-Way Bill GSP account {} refused the login and is blocked until it is saved again: {}", account,
                reason);
        return true;
    }

    /** The provider of one saved account, blocked or not, for a connection test. */
    public EwayBillProvider forConnectionTest(CompanyEwayBillConfig config) {
        return providerFor(toAccount(config));
    }

    private EwayBillProvider providerFor(GspAccount account) {
        if (sandboxPolicy.refuses(account.production())) {
            return new UnconfiguredEwayBillProvider(EwayBillSandboxPolicy.REFUSAL);
        }
        String name = account.gspProvider() == null ? "GENERIC" : account.gspProvider().trim().toUpperCase(Locale.ROOT);
        EwayBillProviderFactory factory = factories.get(name);
        if (factory == null) {
            return new UnconfiguredEwayBillProvider("No adapter for GSP \"" + account.gspProvider()
                    + "\" is installed. Known: " + String.join(", ", factories.keySet()) + ".");
        }
        String key = account.configId() + ":" + account.configVersion();
        EwayBillProvider cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            EwayBillProvider built = factory.create(account);
            // An older version of this account is stale now.
            cache.keySet().removeIf(old -> old.startsWith(account.configId() + ":"));
            cache.put(key, built);
            return built;
        } catch (IllegalStateException e) {
            log.warn("E-Way Bill GSP account {} cannot be used: {}", account, e.getMessage());
            return new UnconfiguredEwayBillProvider(e.getMessage());
        }
    }

    private static GspAccount toAccount(CompanyEwayBillConfig c) {
        return new GspAccount(c.getId(), Objects.requireNonNullElse(c.getVersion(), 0L), c.getCompanyId(),
                c.getGstin(), c.getMode() == com.courier.modules.ewaybill.domain.EwayBillApiMode.PRODUCTION,
                c.getGspProvider(), c.getTransporterId(), c.getApiUsername(), c.getApiPassword(), c.getClientId(),
                c.getClientSecret());
    }
}
