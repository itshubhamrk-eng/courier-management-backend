package com.courier.modules.company.infrastructure;

import com.courier.modules.charge.domain.BranchLookupPort;
import com.courier.modules.company.domain.BranchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Answers the charge module's branch question, backed by the {@code branches} table. */
@Component
@RequiredArgsConstructor
public class CompanyChargeBranchDirectory implements BranchLookupPort {

    private final BranchRepository branchRepository;

    @Override
    @Transactional(readOnly = true)
    public boolean exists(UUID branchId, UUID companyId) {
        return branchId != null && companyId != null
                && branchRepository.findByIdWithinCompany(branchId, companyId).isPresent();
    }
}
