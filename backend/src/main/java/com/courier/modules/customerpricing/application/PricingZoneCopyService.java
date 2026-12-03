package com.courier.modules.customerpricing.application;

import java.util.UUID;

/**
 * Copies one TBB customer's whole pricing setup (zones, their districts/cities, rate cards) to
 * another TBB customer, all-or-nothing.
 */
public interface PricingZoneCopyService {

    /**
     * @throws com.courier.shared.exception.BusinessRuleException when the customers are unsuitable, the
     *         source has nothing to copy, or anything clashes with the target's existing setup (the
     *         message lists every clash and nothing is written)
     */
    CopyResult copy(UUID sourceCustomerId, UUID targetCustomerId);

    record CopyResult(int zonesCreated, int locationsCreated, int ratesCopied) {
    }
}
