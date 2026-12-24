package com.courier.modules.districtfreight.domain;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * The fixed six weight slabs shared by {@link DistrictLevelFreight} and
 * {@link DistrictToDistrictFreight}. The COMPLETE weight prices at exactly one slab's per-KG
 * rate; slabs after the first start just past the previous slab's upper bound, so a fractional
 * weight such as 15.002 lands in the next slab instead of in a gap.
 */
public final class WeightSlabs {

    private WeightSlabs() {
    }

    /** Empty when the weight is null or outside every slab (below 1 or over 2000 KG). */
    public static Optional<DistrictLevelFreight.SlabMatch> match(BigDecimal weight, BigDecimal r1To15,
            BigDecimal r16To50, BigDecimal r51To100, BigDecimal r101To1000, BigDecimal r1001To1500,
            BigDecimal r1501To2000) {
        if (weight == null) {
            return Optional.empty();
        }
        if (between(weight, 1, 15)) {
            return slab("1-15 KG", r1To15);
        }
        if (above(weight, 15, 50)) {
            return slab("16-50 KG", r16To50);
        }
        if (above(weight, 50, 100)) {
            return slab("51-100 KG", r51To100);
        }
        if (above(weight, 100, 1000)) {
            return slab("101-1000 KG", r101To1000);
        }
        if (above(weight, 1000, 1500)) {
            return slab("1001-1500 KG", r1001To1500);
        }
        if (above(weight, 1500, 2000)) {
            return slab("1501-2000 KG", r1501To2000);
        }
        return Optional.empty();
    }

    private static Optional<DistrictLevelFreight.SlabMatch> slab(String label, BigDecimal ratePerKg) {
        return Optional.of(new DistrictLevelFreight.SlabMatch(label, ratePerKg));
    }

    private static boolean above(BigDecimal value, int loExclusive, int hi) {
        return value.compareTo(BigDecimal.valueOf(loExclusive)) > 0 && value.compareTo(BigDecimal.valueOf(hi)) <= 0;
    }

    private static boolean between(BigDecimal value, int lo, int hi) {
        return value.compareTo(BigDecimal.valueOf(lo)) >= 0 && value.compareTo(BigDecimal.valueOf(hi)) <= 0;
    }
}
