package com.courier.modules.company.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserPlacementTest {

    @Test
    void vendorTabListsUsersOfVendorBranches() {
        assertThat(UserPlacement.VENDOR.branchType()).isEqualTo(BranchType.PICKUP_DELIVERY_PARTNER);
    }

    @Test
    void eachBranchTabMatchesItsOwnBranchType() {
        assertThat(UserPlacement.CP.branchType()).isEqualTo(BranchType.CP);
        assertThat(UserPlacement.BRANCH.branchType()).isEqualTo(BranchType.BRANCH);
        assertThat(UserPlacement.HUB.branchType()).isEqualTo(BranchType.HUB);
    }

    @Test
    void companyTabHasNoBranchType() {
        assertThat(UserPlacement.COMPANY.branchType()).isNull();
    }
}
