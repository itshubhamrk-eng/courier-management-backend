package com.courier.modules.charge.domain;

import java.util.UUID;

/**
 * What the charge module needs to know about branches, and nothing more.
 * {@code modules/company} supplies the adapter.
 */
public interface BranchLookupPort {

    /** Whether {@code branchId} is a branch of {@code companyId}. */
    boolean exists(UUID branchId, UUID companyId);
}
