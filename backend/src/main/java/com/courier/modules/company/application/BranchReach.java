package com.courier.modules.company.application;

import java.util.UUID;

/**
 * Whether a user has a branch of their own: placed at one, or managing one. Staff with none
 * (company-level) reach every branch of their company; staff with one reach only it.
 */
@FunctionalInterface
public interface BranchReach {

    boolean hasOwnBranch(UUID userId, UUID companyId);
}
