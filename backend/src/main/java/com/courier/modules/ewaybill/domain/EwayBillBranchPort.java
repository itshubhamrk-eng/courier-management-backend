package com.courier.modules.ewaybill.domain;

import java.util.Optional;
import java.util.UUID;

/** What E-Way Bills need to know about a branch: where its vehicles start from. Implemented in the company module. */
public interface EwayBillBranchPort {

    record BranchPlace(String city, String pincode) {
    }

    /** Empty for a foreign or unknown branch. */
    Optional<BranchPlace> findPlace(UUID branchId, UUID companyId);
}
