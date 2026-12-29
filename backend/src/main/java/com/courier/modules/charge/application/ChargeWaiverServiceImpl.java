package com.courier.modules.charge.application;

import com.courier.modules.charge.domain.BranchLookupPort;
import com.courier.modules.charge.domain.Charge;
import com.courier.modules.charge.domain.ChargeRepository;
import com.courier.modules.charge.domain.ChargeWaiver;
import com.courier.modules.charge.domain.ChargeWaiverRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** See {@link ChargeWaiverService}. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChargeWaiverServiceImpl implements ChargeWaiverService {

    private static final String ENTITY = "ChargeWaiver";
    private static final String ADMIN = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    private final ChargeWaiverRepository repository;
    private final ChargeRepository chargeRepository;
    private final BranchLookupPort branchLookup;
    private final AuditService auditService;

    @Override
    @Transactional(readOnly = true)
    @PreAuthorize(ADMIN + " or hasAuthority('CHARGE_READ')")
    public List<View> list(UUID branchId) {
        UUID companyId = requireCompany();
        requireBranch(branchId, companyId);
        return views(repository.findByBranch(companyId, branchId).stream()
                .map(ChargeWaiver::getChargeId).toList(), companyId);
    }

    @Override
    @Transactional
    @PreAuthorize(ADMIN)
    public List<View> replace(UUID branchId, List<UUID> chargeIds) {
        UUID companyId = requireCompany();
        requireBranch(branchId, companyId);
        Set<UUID> wanted = new LinkedHashSet<>(chargeIds);
        for (UUID chargeId : wanted) {
            if (chargeRepository.findByIdWithinCompany(chargeId, companyId).isEmpty()) {
                throw new BusinessRuleException("No such charge: " + chargeId);
            }
        }

        Set<UUID> kept = new LinkedHashSet<>();
        boolean changed = false;
        for (ChargeWaiver row : repository.findByBranch(companyId, branchId)) {
            // A second row for the same charge (two saves at once) goes too.
            if (!wanted.contains(row.getChargeId()) || !kept.add(row.getChargeId())) {
                row.softDelete(SecurityUtils.getCurrentUserId().orElse(null));
                repository.save(row);
                changed = true;
            }
        }
        for (UUID chargeId : wanted) {
            if (!kept.contains(chargeId)) {
                repository.save(ChargeWaiver.builder().branchId(branchId).chargeId(chargeId).build());
                changed = true;
            }
        }

        if (changed) {
            log.info("Charge waivers of branch {} set to {} charge(s) in company {}",
                    branchId, wanted.size(), companyId);
            auditService.record(AuditAction.CHARGE_WAIVERS_UPDATED, ENTITY, branchId,
                    Map.of("chargeIds", wanted.toString()));
        }
        return views(List.copyOf(wanted), companyId);
    }

    /** A waiver whose charge has since been deleted is not shown. */
    private List<View> views(List<UUID> chargeIds, UUID companyId) {
        return chargeIds.stream()
                .distinct()
                .map(id -> chargeRepository.findByIdWithinCompany(id, companyId))
                .flatMap(Optional::stream)
                .map(c -> new View(c.getId(), c.getChargeName()))
                .sorted(Comparator.comparing(View::chargeName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private void requireBranch(UUID branchId, UUID companyId) {
        if (!branchLookup.exists(branchId, companyId)) {
            throw new BusinessRuleException("No such branch: " + branchId);
        }
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Charges belong to a company, so this "
                        + "operation must be performed by a user of that company."));
    }
}
