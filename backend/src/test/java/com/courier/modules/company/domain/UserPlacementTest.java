package com.courier.modules.company.domain;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class UserPlacementTest {

    @Test
    void vendorUsersAreThoseAtAPickupAndDeliveryPartnerBranch() {
        assertThat(UserPlacement.VENDOR.branchType()).isEqualTo(BranchType.PICKUP_DELIVERY_PARTNER);
    }

    @Test
    void companyHasNoBranchAndEveryOtherPlacementHasItsOwnBranchType() {
        assertThat(UserPlacement.COMPANY.branchType()).isNull();
        assertThat(UserPlacement.CP.branchType()).isEqualTo(BranchType.CP);
        assertThat(UserPlacement.BRANCH.branchType()).isEqualTo(BranchType.BRANCH);
        assertThat(UserPlacement.HUB.branchType()).isEqualTo(BranchType.HUB);
        assertThat(Arrays.stream(UserPlacement.values()).filter(p -> p != UserPlacement.COMPANY)
                .map(UserPlacement::branchType).distinct().count())
                .isEqualTo(UserPlacement.values().length - 1);
    }
}
