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

    /**
     * Adds every district/city of {@code sourceZoneId} (any customer's zone) to {@code targetZoneId}.
     * A location already covered by any zone of the target's customer is skipped and listed, not refused.
     *
     * @throws com.courier.shared.exception.BusinessRuleException when the zones are the same, the target
     *         is a catch-all zone, or the source has no districts/cities
     */
    LocationCopyResult copyLocations(UUID sourceZoneId, UUID targetZoneId);

    /** {@code skipped} holds one readable line per location left out, naming the zone that covers it. */
    record LocationCopyResult(int added, java.util.List<String> skipped, PricingZoneView zone) {
    }
}
