package com.courier.modules.shipment.application;

import com.courier.modules.districtfreight.application.FreightCalculationResult;
import com.courier.modules.pricing.application.PricingResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A TBB Customer zone-priced booking drops the Pricing Engine's general lines (fuel,
 *  handling, insurance, applicable charges) and their GST; anything else is untouched. */
class CustomerLevelChargesTest {

    private static BigDecimal bd(String v) { return new BigDecimal(v); }

    /** Freight 100, fuel 10, handling 5, ODA 0, insurance 3, applicable 2 -> subtotal 120,
     *  GST 18% = 21.60, net 141.60. */
    private static PricingResult engine() {
        return new PricingResult(null, null, bd("10"), bd("0"), bd("10"), bd("100"),
                bd("10"), bd("5"), bd("0"), bd("3"), bd("2"), List.of(),
                bd("21.60"), bd("0"), bd("0"), bd("141.60"), null);
    }

    private static FreightCalculationResult freight(String zoneName) {
        return new FreightCalculationResult(null, null, "BR", "Branch", null, "D", "District", null, "411001",
                "Pune", bd("10"), "slab", bd("10"), bd("100"), false, bd("0"), bd("100"), zoneName, bd("25"));
    }

    @Test
    void zonePricedBookingKeepsOnlyFreightAndItsGst() {
        PricingResult p = ShipmentServiceImpl.customerLevel(engine(), freight("Zone A"));
        assertThat(p.fuelCharge()).isZero();
        assertThat(p.handlingCharge()).isZero();
        assertThat(p.insuranceCharge()).isZero();
        assertThat(p.applicableCharges()).isZero();
        assertThat(p.applicableChargeLines()).isEmpty();
        assertThat(p.gstAmount()).isEqualByComparingTo("18.00");
        assertThat(p.netAmount()).isEqualByComparingTo("118.00");
        assertThat(p.freight()).isEqualByComparingTo("100");
    }

    @Test
    void otherBookingsAreUnchanged() {
        PricingResult original = engine();
        assertThat(ShipmentServiceImpl.customerLevel(original, freight(null))).isSameAs(original);
        assertThat(ShipmentServiceImpl.customerLevel(original, null)).isSameAs(original);
    }
}
