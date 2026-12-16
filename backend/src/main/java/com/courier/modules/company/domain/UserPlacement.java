package com.courier.modules.company.domain;

/**
 * Where a user sits in the company — mutually exclusive for the search filter, matching
 * how the Users screen splits its listing into tabs. Not stored; derived at query time
 * from {@code users.branch_id} and, when set, the referenced branch's
 * {@link BranchType}. {@code users.hub_id} plays no part here — it is a legacy column
 * with no FK and no writer; a hub placement is a branch whose {@code branchType} is
 * {@code HUB}, not a separate hub_id, same as branch staffing generally.
 */
public enum UserPlacement {

    /** No branch — a company-level user (e.g. COMPANY_ADMIN, finance staff). */
    COMPANY(null),

    /** Placed at a channel-partner branch ({@link BranchType#CP}). */
    CP(BranchType.CP),

    /** Placed at a regular branch ({@link BranchType#BRANCH}). */
    BRANCH(BranchType.BRANCH),

    /** Placed at a hub ({@link BranchType#HUB}). */
    HUB(BranchType.HUB),

    /** A vendor's own login ({@link BranchType#PICKUP_DELIVERY_PARTNER}). */
    VENDOR(BranchType.PICKUP_DELIVERY_PARTNER);

    private final BranchType branchType;

    UserPlacement(BranchType branchType) {
        this.branchType = branchType;
    }

    /** The branch type a user of this placement sits at; {@code null} for {@link #COMPANY}. */
    public BranchType branchType() {
        return branchType;
    }
}
