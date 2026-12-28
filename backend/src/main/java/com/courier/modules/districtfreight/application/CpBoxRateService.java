package com.courier.modules.districtfreight.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** A per-box CP branch's rate list: one row per destination District. */
public interface CpBoxRateService {

    /** A null {@code odaApplicable}/{@code odaCharge} means the default (applicable, 250). */
    record SaveCommand(UUID branchId, UUID districtId, BigDecimal ratePerBox, Boolean odaApplicable,
                       BigDecimal odaCharge, Long expectedVersion) {
    }

    record View(UUID id, UUID branchId, UUID districtId, String districtName, String stateName,
                BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge, String status, Long version) {
    }

    enum UpsertOutcome {
        CREATED, UPDATED
    }

    /** Refuses a branch that cannot have box rates: not one of this company's CP branches. Its
     *  rate type is not checked, so rates can be set up before the CP is switched to Per Box. */
    void requireBoxRateCp(UUID branchId);

    View create(SaveCommand command);

    View update(UUID id, SaveCommand command);

    /**
     * Creates the CP + district row, or updates the one there is. For imports: no version check,
     * the row keeps its status, and a null {@code odaApplicable}/{@code odaCharge} keeps the row's
     * current value. Call it without an outer transaction if one failed district must not roll
     * back the others.
     */
    UpsertOutcome upsert(SaveCommand command);

    /** The CP's rows, by district name. */
    List<View> list(UUID branchId);

    void delete(UUID id);

    View activate(UUID id);

    View deactivate(UUID id);
}
