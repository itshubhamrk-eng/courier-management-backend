package com.courier.modules.districtfreight.domain;

import com.courier.modules.company.domain.BranchRateLevel;
import com.courier.modules.company.domain.BranchRateType;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What District Level Freight needs to know about branches — the "From Station" end of a
 * rate row — and nothing more.
 *
 * <p>District Level Freight owns this interface; {@code modules/company} supplies the
 * adapter. Deliberately its own port, not a reuse of Master's own
 * {@code com.courier.modules.master.domain.BranchLookupPort} or Finance's
 * {@code BranchDirectoryPort} — importing either would make this module depend on
 * another feature's abstraction to talk about branches, the same reasoning Master's own
 * javadoc gives for not reusing Finance's.
 */
public interface BranchLookupPort {

    /** {@code branchType} is the company module's type name, e.g. {@code CP}. {@code postalCode} is
     *  the branch's own pincode, if set. */
    record BranchRef(UUID branchId, String branchCode, String branchName, boolean active,
                     String branchType, BranchRateLevel rateLevel, UUID homeDistrictId, String postalCode,
                     BranchRateType rateType) {

        /** Priced per kg. */
        public BranchRef(UUID branchId, String branchCode, String branchName, boolean active,
                         String branchType, BranchRateLevel rateLevel, UUID homeDistrictId, String postalCode) {
            this(branchId, branchCode, branchName, active, branchType, rateLevel, homeDistrictId, postalCode,
                    BranchRateType.PER_KG);
        }

        /** Without a postal code. */
        public BranchRef(UUID branchId, String branchCode, String branchName, boolean active,
                         String branchType, BranchRateLevel rateLevel, UUID homeDistrictId) {
            this(branchId, branchCode, branchName, active, branchType, rateLevel, homeDistrictId, null);
        }
    }

    Optional<BranchRef> findBranch(UUID branchId, UUID companyId);

    Map<UUID, BranchRef> findBranches(Collection<UUID> branchIds, UUID companyId);

    /**
     * Resolves a "From Station" cell from an Excel import against either the branch code
     * or the branch name, case-insensitively — the sheet names a station by its familiar
     * label, not its id. Code is tried first since it's the stabler identifier; branch name
     * is not unique, so a name match can legitimately return more than one branch — the
     * caller applies the row to each.
     */
    List<BranchRef> findBranchesByLabel(String label, UUID companyId);

    /**
     * The branch a caller is placed at, i.e. the account's own {@code branchId} — not a
     * "From Station" lookup. Used to scope a BRANCH_MANAGER's view to their own branch's
     * rows rather than the whole company's.
     */
    Optional<UUID> findOwnBranchId(UUID userId, UUID companyId);
}
