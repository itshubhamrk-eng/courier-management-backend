package com.courier.modules.districtfreight.domain;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

/**
 * What freight calculation needs to know about a TBB customer charged per box: whether the
 * customer is on per-box pricing at all, and its box rate from one district to a destination district.
 *
 * <p>Owned by this module; implemented in {@code modules/customerpricing}, which keeps the
 * customer box rate list.
 */
public interface CustomerBoxRateLookupPort {

    /** A customer's box rate to one district. */
    record BoxRateRef(UUID id, BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge) {
    }

    /** The customer's display name when it is a customer of {@code companyId} charged per box;
     *  empty for a per-kg customer or an unknown one. */
    Optional<String> perBoxCustomerName(UUID companyId, UUID customerId);

    /** The customer's ACTIVE, not deleted box rate from {@code fromDistrictId} to {@code toDistrictId},
     *  if any. Empty when {@code fromDistrictId} is null: rows without a From district never price. */
    Optional<BoxRateRef> findActive(UUID companyId, UUID customerId, UUID fromDistrictId, UUID toDistrictId);
}
