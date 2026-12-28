package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.CpBoxRate;
import com.courier.modules.districtfreight.domain.CpBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.District;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * CP box rate use cases. The table has no unique key (rows are soft-deleted and kept), so every
 * write that could make a second live row for a CP + district first locks the branch row, then
 * looks for the other row with a locking read.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpBoxRateServiceImpl implements CpBoxRateService {

    private static final String ENTITY = "CpBoxRate";
    private static final String CP = "CP";
    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String READ = "isAuthenticated()";

    private final CpBoxRateRepository repository;
    private final BranchLookupPort branchLookup;
    private final DistrictLookupPort districtLookup;
    private final DistrictService districtService;
    private final StateService stateService;
    private final AuditService auditService;

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public void requireBoxRateCp(UUID branchId) {
        requireCp(branchId, requireCompany());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public View create(SaveCommand c) {
        UUID companyId = requireCompany();
        requireCp(c.branchId(), companyId);
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockBranch(companyId, c.branchId());
        requireDistrictFree(companyId, c.branchId(), district, null);

        CpBoxRate row = newRow(c.branchId(), district.districtId());
        apply(row, c, true);
        return view(save(row), new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public View update(UUID id, SaveCommand c) {
        UUID companyId = requireCompany();
        CpBoxRate row = load(id, companyId);
        if (!row.getBranchId().equals(c.branchId())) {
            throw new BusinessRuleException("A box rate cannot be moved to another CP.");
        }
        if (c.expectedVersion() != null && !Objects.equals(row.getVersion(), c.expectedVersion())) {
            throw new ObjectOptimisticLockingFailureException(CpBoxRate.class, row.getId());
        }
        requireCp(row.getBranchId(), companyId);
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockBranch(companyId, row.getBranchId());
        requireDistrictFree(companyId, row.getBranchId(), district, row.getId());

        row.setDistrictId(district.districtId());
        apply(row, c, true);
        return view(save(row), new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public UpsertOutcome upsert(SaveCommand c) {
        UUID companyId = requireCompany();
        requireCp(c.branchId(), companyId);
        DistrictLookupPort.DistrictRef district = requireDistrict(c.districtId());
        lockBranch(companyId, c.branchId());

        Optional<CpBoxRate> existing = repository
                .findByBranchAndDistrict(companyId, c.branchId(), district.districtId())
                .stream().findFirst();
        CpBoxRate row = existing.orElseGet(() -> newRow(c.branchId(), district.districtId()));
        apply(row, c, false);
        save(row);
        return existing.isPresent() ? UpsertOutcome.UPDATED : UpsertOutcome.CREATED;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public List<View> list(UUID branchId) {
        UUID companyId = requireCompany();
        requireBranch(branchId, companyId);
        Names names = new Names();
        return repository.findByBranch(companyId, branchId).stream()
                .map(r -> view(r, names))
                .sorted(Comparator.comparing(View::districtName,
                        Comparator.nullsLast(String::compareToIgnoreCase)))
                .toList();
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public void delete(UUID id) {
        UUID companyId = requireCompany();
        CpBoxRate row = load(id, companyId);
        row.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        repository.saveAndFlush(row);
        log.info("CP box rate {} deleted in company {} by {}", id, companyId, actor());
        audit(AuditAction.CP_BOX_RATE_DELETED, row);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public View activate(UUID id) {
        UUID companyId = requireCompany();
        CpBoxRate row = load(id, companyId);
        if (row.isActive()) {
            return view(row, new Names());
        }
        DistrictLookupPort.DistrictRef district = requireDistrict(row.getDistrictId());
        lockBranch(companyId, row.getBranchId());
        requireDistrictFree(companyId, row.getBranchId(), district, row.getId());
        row.activate();
        CpBoxRate saved = repository.saveAndFlush(row);
        audit(AuditAction.CP_BOX_RATE_ACTIVATED, saved);
        return view(saved, new Names());
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public View deactivate(UUID id) {
        CpBoxRate row = load(id, requireCompany());
        if (!row.isActive()) {
            return view(row, new Names());
        }
        row.deactivate();
        CpBoxRate saved = repository.saveAndFlush(row);
        audit(AuditAction.CP_BOX_RATE_DEACTIVATED, saved);
        return view(saved, new Names());
    }

    // ------------------------------------------------------------------ helpers

    private static CpBoxRate newRow(UUID branchId, UUID districtId) {
        return CpBoxRate.builder().branchId(branchId).districtId(districtId).build();
    }

    /** @param defaultOda whether a null ODA field resets to the default rather than keeping the row's value */
    private static void apply(CpBoxRate row, SaveCommand c, boolean defaultOda) {
        row.setRatePerBox(c.ratePerBox());
        if (c.odaApplicable() != null || defaultOda) {
            row.setOdaApplicable(c.odaApplicable() == null || c.odaApplicable());
        }
        if (c.odaCharge() != null) {
            row.setOdaCharge(c.odaCharge());
        } else if (defaultOda) {
            row.setOdaCharge(CpBoxRate.DEFAULT_ODA_CHARGE);
        }
        row.applyInvariants();
    }

    /** Flushes before auditing: recording switches the company binding (see PricingZoneServiceImpl.activate). */
    private CpBoxRate save(CpBoxRate row) {
        CpBoxRate saved = repository.saveAndFlush(row);
        log.info("CP box rate {} saved for branch {} by {}", saved.getId(), saved.getBranchId(), actor());
        audit(AuditAction.CP_BOX_RATE_SAVED, saved);
        return saved;
    }

    private void audit(AuditAction action, CpBoxRate row) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("branchId", row.getBranchId().toString());
        details.put("districtId", row.getDistrictId().toString());
        details.put("ratePerBox", row.getRatePerBox().toPlainString());
        auditService.record(action, ENTITY, row.getId(), details);
    }

    private BranchLookupPort.BranchRef requireBranch(UUID branchId, UUID companyId) {
        if (branchId == null) {
            throw new BusinessRuleException("A CP branch is required.");
        }
        return branchLookup.findBranch(branchId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
    }

    private void requireCp(UUID branchId, UUID companyId) {
        if (!CP.equals(requireBranch(branchId, companyId).branchType())) {
            throw new BusinessRuleException("Box rates are only for CP branches.");
        }
    }

    private DistrictLookupPort.DistrictRef requireDistrict(UUID districtId) {
        if (districtId == null) {
            throw new BusinessRuleException("A destination district is required.");
        }
        DistrictLookupPort.DistrictRef district = districtLookup.findDistrict(districtId)
                .orElseThrow(() -> new BusinessRuleException("No such district: " + districtId));
        if (!district.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a destination.".formatted(district.code()));
        }
        return district;
    }

    private void lockBranch(UUID companyId, UUID branchId) {
        repository.lockBranch(companyId, branchId)
                .orElseThrow(() -> new ResourceNotFoundException("Branch", branchId));
    }

    private void requireDistrictFree(UUID companyId, UUID branchId, DistrictLookupPort.DistrictRef district,
                                     UUID excludeId) {
        boolean taken = repository.findByBranchAndDistrict(companyId, branchId, district.districtId())
                .stream().anyMatch(r -> !r.getId().equals(excludeId));
        if (taken) {
            throw new DuplicateResourceException("%s already has a box rate for this CP."
                    .formatted(district.name()));
        }
    }

    private CpBoxRate load(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    private View view(CpBoxRate r, Names names) {
        Optional<District> district = names.district(r.getDistrictId());
        return new View(r.getId(), r.getBranchId(), r.getDistrictId(),
                district.map(District::getName).orElse(null),
                district.map(d -> names.state(d.getStateId())).orElse(null),
                r.getRatePerBox(), r.isOdaApplicable(), r.getOdaCharge(), r.getStatus().name(), r.getVersion());
    }

    /** Per-call memo, so a list does not look the same state up once per row. */
    private final class Names {
        private final Map<UUID, String> states = new HashMap<>();

        Optional<District> district(UUID id) {
            try {
                return Optional.of(districtService.getById(id));
            } catch (ResourceNotFoundException e) {
                return Optional.empty();
            }
        }

        String state(UUID id) {
            return states.computeIfAbsent(id, k -> {
                try {
                    return stateService.getById(k).getName();
                } catch (ResourceNotFoundException e) {
                    return null;
                }
            });
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Box rates belong to a company."));
    }

    private String actor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }
}
