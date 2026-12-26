package com.courier.modules.customerpricing.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** A per-box customer's rate list: one row per From district + destination (To) District. */
public interface CustomerBoxRateService {

    /** A null {@code odaApplicable}/{@code odaCharge} means the default (applicable, 250). */
    /** {@code districtId} is the To district. */
    record SaveCommand(UUID customerId, UUID fromDistrictId, UUID districtId, BigDecimal ratePerBox,
                       Boolean odaApplicable, BigDecimal odaCharge, Long expectedVersion) {
    }

    /** {@code districtId}/{@code districtName}/{@code stateName} are the To district's. A null
     *  {@code fromDistrictId} is a row saved before From districts existed ("From: not set"). */
    record View(UUID id, UUID customerId, UUID fromDistrictId, String fromDistrictName, UUID districtId,
                String districtName, String stateName, BigDecimal ratePerBox, boolean odaApplicable,
                BigDecimal odaCharge, String status, Long version) {
    }

    enum UpsertOutcome {
        CREATED, UPDATED
    }

    /** Refuses a customer that cannot have box rates: not one of this company's TBB customers. */
    void requireBoxRateCustomer(UUID customerId);

    View create(SaveCommand command);

    View update(UUID id, SaveCommand command);

    /**
     * Creates the customer + From + To district row, or updates the one there is. For imports: no version
     * check, the row keeps its status, and a null {@code odaApplicable}/{@code odaCharge} keeps the
     * row's current value. Call it without an outer transaction if one failed district must not
     * roll back the others.
     */
    UpsertOutcome upsert(SaveCommand command);

    /** The customer's rows from {@code fromDistrictId}, by To district name; all its rows (those
     *  without a From district last) when {@code fromDistrictId} is null. */
    List<View> list(UUID customerId, UUID fromDistrictId);

    void delete(UUID id);

    View activate(UUID id);

    View deactivate(UUID id);
}
