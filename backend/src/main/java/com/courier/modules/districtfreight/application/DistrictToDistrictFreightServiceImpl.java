package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.DistrictToDistrictFreightSearchRequest;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * District to District Freight use cases. Company isolation is the same two layers as
 * {@link DistrictLevelFreightServiceImpl}: the Hibernate filter, plus
 * {@code findByIdWithinCompany} on every single-row load.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DistrictToDistrictFreightServiceImpl implements DistrictToDistrictFreightService {

    private static final String ENTITY = "DistrictToDistrictFreight";
    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";
    private static final String READ =
            "hasAnyRole('" + Roles.COMPANY_ADMIN + "','" + Roles.BRANCH_MANAGER + "')";

    private final DistrictToDistrictFreightRepository repository;
    private final DistrictLookupPort districtLookup;
    private final AuditService auditService;

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public DistrictToDistrictFreight create(SaveDistrictToDistrictFreightRequest request) {
        UUID companyId = requireCompany();
        DistrictToDistrictFreight freight = new DistrictToDistrictFreight();
        applyPair(freight, request, companyId, null);
        applyRates(freight, request);
        if (request.status() != null) {
            freight.setStatus(request.status());
        }

        DistrictToDistrictFreight saved = repository.save(freight);
        log.info("District to District Freight {} created in company {} by {}",
                saved.getId(), companyId, currentActor());
        auditService.record(AuditAction.DISTRICT_FREIGHT_CREATED, ENTITY, saved.getId(), auditDetails(saved));
        return saved;
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public DistrictToDistrictFreight update(UUID id, SaveDistrictToDistrictFreightRequest request) {
        UUID companyId = requireCompany();
        DistrictToDistrictFreight freight = loadOrThrow(id, companyId);
        requireCurrentVersion(freight, request.version());
        applyPair(freight, request, companyId, id);
        applyRates(freight, request);
        if (request.status() != null) {
            freight.setStatus(request.status());
        }

        DistrictToDistrictFreight saved = repository.save(freight);
        log.info("District to District Freight {} updated in company {} by {}", id, companyId, currentActor());
        auditService.record(AuditAction.DISTRICT_FREIGHT_UPDATED, ENTITY, saved.getId(), auditDetails(saved));
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public DistrictToDistrictFreight getById(UUID id) {
        return loadOrThrow(id, requireCompany());
    }

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(READ)
    public Page<DistrictToDistrictFreight> search(DistrictToDistrictFreightSearchRequest search, Pageable pageable) {
        return repository.findAll(matching(search == null ? DistrictToDistrictFreightSearchRequest.empty() : search),
                pageable);
    }

    @Override
    @Transactional
    @PreAuthorize(WRITE)
    public void delete(UUID id) {
        UUID companyId = requireCompany();
        DistrictToDistrictFreight freight = loadOrThrow(id, companyId);
        freight.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
        repository.save(freight);
        log.info("District to District Freight {} deleted in company {} by {}", id, companyId, currentActor());
        auditService.record(AuditAction.DISTRICT_FREIGHT_DELETED, ENTITY, id, Map.of());
    }

    // -------------------------------------------------------------------- helpers

    /** Names are not stored on the row, so {@code q} is first resolved to district and state ids. */
    private Specification<DistrictToDistrictFreight> matching(DistrictToDistrictFreightSearchRequest search) {
        boolean hasText = search.q() != null && !search.q().isBlank();
        Set<UUID> textDistricts = hasText ? districtLookup.searchDistrictIds(search.q()) : Set.of();
        Set<UUID> textStates = hasText ? districtLookup.searchStateIds(search.q()) : Set.of();

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (search.fromDistrictId() != null && !search.fromDistrictId().isEmpty()) {
                predicates.add(root.get("fromDistrictId").in(search.fromDistrictId()));
            }
            if (search.toDistrictId() != null && !search.toDistrictId().isEmpty()) {
                predicates.add(root.get("toDistrictId").in(search.toDistrictId()));
            }
            if (search.toStateId() != null && !search.toStateId().isEmpty()) {
                predicates.add(root.get("toStateId").in(search.toStateId()));
            }
            if (search.status() != null && !search.status().isEmpty()) {
                predicates.add(root.get("status").in(search.status()));
            }
            if (hasText) {
                List<Predicate> byName = new ArrayList<>();
                if (!textDistricts.isEmpty()) {
                    byName.add(root.get("fromDistrictId").in(textDistricts));
                    byName.add(root.get("toDistrictId").in(textDistricts));
                }
                if (!textStates.isEmpty()) {
                    byName.add(root.get("toStateId").in(textStates));
                }
                // an empty OR is false: text matching no name returns no rows
                predicates.add(cb.or(byName.toArray(Predicate[]::new)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private DistrictToDistrictFreight loadOrThrow(UUID id, UUID companyId) {
        return repository.findByIdWithinCompany(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
    }

    /** Validates From + exactly one destination, checks the pair is free, then sets it. */
    private void applyPair(DistrictToDistrictFreight freight, SaveDistrictToDistrictFreightRequest request,
                           UUID companyId, UUID excludeId) {
        if ((request.toDistrictId() == null) == (request.toStateId() == null)) {
            throw new BusinessRuleException("Choose either a district or a state, not both and not neither.");
        }
        DistrictLookupPort.DistrictRef from = requireDistrict(request.fromDistrictId(), "From District");
        String toName;
        boolean taken;
        if (request.toDistrictId() != null) {
            DistrictLookupPort.DistrictRef to = requireDistrict(request.toDistrictId(), "destination");
            toName = to.name();
            taken = repository.isDistrictPairTaken(companyId, from.districtId(), to.districtId(), excludeId);
        } else {
            DistrictLookupPort.StateRef to = districtLookup.findState(request.toStateId())
                    .orElseThrow(() -> new BusinessRuleException("No such state: " + request.toStateId()));
            if (!to.active()) {
                throw new BusinessRuleException(
                        "State %s is inactive and cannot be used as a destination.".formatted(to.code()));
            }
            toName = to.name();
            taken = repository.isStatePairTaken(companyId, from.districtId(), to.stateId(), excludeId);
        }
        if (taken) {
            throw new DuplicateResourceException(
                    "A District to District Freight rate from %s to %s already exists."
                            .formatted(from.name(), toName));
        }
        freight.setFromDistrictId(from.districtId());
        freight.setToDistrictId(request.toDistrictId());
        freight.setToStateId(request.toStateId());
    }

    private DistrictLookupPort.DistrictRef requireDistrict(UUID districtId, String role) {
        if (districtId == null) {
            throw new BusinessRuleException("A From District is required.");
        }
        DistrictLookupPort.DistrictRef district = districtLookup.findDistrict(districtId)
                .orElseThrow(() -> new BusinessRuleException("No such district: " + districtId));
        if (!district.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a %s.".formatted(district.code(), role));
        }
        return district;
    }

    private void applyRates(DistrictToDistrictFreight freight, SaveDistrictToDistrictFreightRequest r) {
        freight.setRate1To15(r.rate1To15());
        freight.setRate16To50(r.rate16To50());
        freight.setRate51To100(r.rate51To100());
        freight.setRate101To1000(r.rate101To1000());
        freight.setRate1001To1500(r.rate1001To1500());
        freight.setRate1501To2000(r.rate1501To2000());
        freight.setOdaApplicable(r.odaApplicable() == null || r.odaApplicable());
        freight.setOdaCharge(r.odaCharge() == null ? new BigDecimal("250.0000") : r.odaCharge());
        if (freight.getStatus() == null) {
            freight.setStatus(DistrictFreightStatus.ACTIVE);
        }
    }

    private Map<String, Object> auditDetails(DistrictToDistrictFreight f) {
        return Map.of(
                "fromDistrictId", String.valueOf(f.getFromDistrictId()),
                "toDistrictId", String.valueOf(f.getToDistrictId()),
                "toStateId", String.valueOf(f.getToStateId()),
                "rates", "%s/%s/%s/%s/%s/%s".formatted(f.getRate1To15(), f.getRate16To50(), f.getRate51To100(),
                        f.getRate101To1000(), f.getRate1001To1500(), f.getRate1501To2000()),
                "odaApplicable", f.isOdaApplicable(),
                "odaCharge", String.valueOf(f.getOdaCharge()),
                "status", String.valueOf(f.getStatus()));
    }

    private void requireCurrentVersion(DistrictToDistrictFreight freight, Long expectedVersion) {
        if (expectedVersion == null) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED, "version is required to update a rate.");
        }
        if (!Objects.equals(freight.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(DistrictToDistrictFreight.class, freight.getId());
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. District to District Freight rows belong to a "
                        + "company, so this operation must be performed by a user of that company."));
    }

    private String currentActor() {
        return SecurityUtils.getCurrentUserId().map(UUID::toString).orElse("system");
    }
}
