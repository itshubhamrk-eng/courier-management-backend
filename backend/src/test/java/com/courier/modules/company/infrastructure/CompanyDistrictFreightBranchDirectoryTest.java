package com.courier.modules.company.infrastructure;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRateType;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.BranchType;
import com.courier.modules.company.domain.CompanyUserRepository;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CompanyDistrictFreightBranchDirectoryTest {

    private final BranchRepository branches = mock(BranchRepository.class);
    private final CompanyDistrictFreightBranchDirectory directory =
            new CompanyDistrictFreightBranchDirectory(branches, mock(CompanyUserRepository.class));

    @Test
    void branchRefCarriesTheRateType() {
        UUID company = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        Branch branch = Branch.builder().branchCode("CP-STR").branchName("Satara CP")
                .branchType(BranchType.CP).rateType(BranchRateType.PER_BOX).build();
        branch.setId(id);
        when(branches.findByIdWithinCompany(id, company)).thenReturn(Optional.of(branch));

        assertThat(directory.findBranch(id, company)).get()
                .extracting(BranchLookupPort.BranchRef::rateType).isEqualTo(BranchRateType.PER_BOX);
    }
}
