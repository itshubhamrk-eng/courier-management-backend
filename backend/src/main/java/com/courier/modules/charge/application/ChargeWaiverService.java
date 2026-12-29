package com.courier.modules.charge.application;

import java.util.List;
import java.util.UUID;

/**
 * The charges one branch does not pay. A company's charges apply to every booking; a waiver
 * leaves one off the bookings made at that branch.
 */
public interface ChargeWaiverService {

    /** One waived charge. */
    record View(UUID chargeId, String chargeName) {
    }

    /** The branch's waived charges, by name. Same readers as charges themselves. */
    List<View> list(UUID branchId);

    /** Replaces the branch's waived set; empty clears it. {@code COMPANY_ADMIN} only. */
    List<View> replace(UUID branchId, List<UUID> chargeIds);
}
