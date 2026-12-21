package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.ewaybill.domain.EwayBillBranchPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/** Answers the E-Way Bill module's question about branches. See {@code ManifestBranchDirectory}. */
@Component
@RequiredArgsConstructor
public class EwayBillBranchDirectory implements EwayBillBranchPort {

    private final BranchRepository branchRepository;

    @Override
    @Transactional(readOnly = true)
    public Optional<BranchPlace> findPlace(UUID branchId, UUID companyId) {
        if (branchId == null || companyId == null) {
            return Optional.empty();
        }
        return branchRepository.findByIdWithinCompany(branchId, companyId)
                .map(b -> new BranchPlace(b.getCity(), b.getPostalCode()));
    }
}
