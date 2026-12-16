package com.courier.modules.shipment.application;

import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.shipment.application.ShipmentMoneyPlanner.Delta;
import com.courier.modules.shipment.application.ShipmentMoneyPlanner.MoneyState;
import com.courier.modules.shipment.domain.ShipmentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ShipmentMoneyPlannerTest {

    private static final UUID BOOKING = UUID.randomUUID();
    private static final UUID DELIVERY = UUID.randomUUID();

    private static MoneyState paid(ShipmentStatus status, String net) {
        return new MoneyState(status, false, true, false, false, new BigDecimal(net),
                false, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private static MoneyState toPay(ShipmentStatus status, boolean atDeliveryBranch, String net) {
        return new MoneyState(status, atDeliveryBranch, false, true, false, new BigDecimal(net),
                false, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @Test
    @DisplayName("a PAID amount cut from 500 to 450 refunds 50 to the booking branch, nothing else")
    void paidAmountChange() {
        assertThat(ShipmentMoneyPlanner.deltas(paid(ShipmentStatus.DELIVERED, "500"),
                paid(ShipmentStatus.DELIVERED, "450"), BOOKING, DELIVERY))
                .containsExactly(new Delta(SubTransactionType.SBK, BOOKING, new BigDecimal("-50")));
    }

    @Test
    @DisplayName("nothing changes money: no deltas")
    void noChange() {
        assertThat(ShipmentMoneyPlanner.deltas(paid(ShipmentStatus.BOOKED, "500"),
                paid(ShipmentStatus.BOOKED, "500.00"), BOOKING, DELIVERY)).isEmpty();
    }

    @Test
    @DisplayName("PAID to TO_PAY after delivery: booking debit refunded, delivery branch now owes TO_PAY")
    void paidToToPayAfterDelivery() {
        assertThat(ShipmentMoneyPlanner.deltas(paid(ShipmentStatus.DELIVERED, "500"),
                toPay(ShipmentStatus.DELIVERED, true, "450"), BOOKING, DELIVERY))
                .containsExactlyInAnyOrder(
                        new Delta(SubTransactionType.SBK, BOOKING, new BigDecimal("-500")),
                        new Delta(SubTransactionType.TPY, DELIVERY, new BigDecimal("450")));
    }

    @Test
    @DisplayName("TO_PAY is only owed once the shipment is at its delivery branch")
    void toPayNotYetDue() {
        assertThat(ShipmentMoneyPlanner.deltas(toPay(ShipmentStatus.DISPATCHED, false, "500"),
                toPay(ShipmentStatus.DISPATCHED, false, "600"), BOOKING, DELIVERY)).isEmpty();
        assertThat(ShipmentMoneyPlanner.deltas(toPay(ShipmentStatus.IN_SCAN, false, "500"),
                toPay(ShipmentStatus.IN_SCAN, false, "600"), BOOKING, DELIVERY)).isEmpty();
        assertThat(ShipmentMoneyPlanner.deltas(toPay(ShipmentStatus.IN_SCAN, true, "500"),
                toPay(ShipmentStatus.IN_SCAN, true, "600"), BOOKING, DELIVERY))
                .containsExactly(new Delta(SubTransactionType.TPY, DELIVERY, new BigDecimal("100")));
    }

    @Test
    @DisplayName("COD is owed only once delivered")
    void codOnlyWhenDelivered() {
        MoneyState codOut = new MoneyState(ShipmentStatus.OUT_FOR_DELIVERY, true, false, false, true,
                new BigDecimal("300"), false, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(ShipmentMoneyPlanner.deltas(paid(ShipmentStatus.OUT_FOR_DELIVERY, "300"), codOut, BOOKING, DELIVERY))
                .containsExactly(new Delta(SubTransactionType.SBK, BOOKING, new BigDecimal("-300")));
        MoneyState codDone = new MoneyState(ShipmentStatus.DELIVERED, true, false, false, true,
                new BigDecimal("300"), false, BigDecimal.ZERO, false, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        assertThat(ShipmentMoneyPlanner.deltas(paid(ShipmentStatus.DELIVERED, "300"), codDone, BOOKING, DELIVERY))
                .containsExactlyInAnyOrder(new Delta(SubTransactionType.SBK, BOOKING, new BigDecimal("-300")),
                        new Delta(SubTransactionType.COD, DELIVERY, new BigDecimal("300")));
    }

    @Test
    @DisplayName("commissions move only when already credited: booking commission and delivery credits")
    void commissionsOnlyWhenCredited() {
        MoneyState before = new MoneyState(ShipmentStatus.DELIVERED, true, true, false, false, new BigDecimal("500"),
                true, new BigDecimal("40"), true, new BigDecimal("10"), new BigDecimal("25"), new BigDecimal("15"));
        MoneyState after = new MoneyState(ShipmentStatus.DELIVERED, true, true, false, false, new BigDecimal("500"),
                true, new BigDecimal("30"), true, new BigDecimal("20"), new BigDecimal("25"), BigDecimal.ZERO);
        assertThat(ShipmentMoneyPlanner.deltas(before, after, BOOKING, DELIVERY)).containsExactlyInAnyOrder(
                new Delta(SubTransactionType.COM, BOOKING, new BigDecimal("-10")),
                new Delta(SubTransactionType.DRS, DELIVERY, new BigDecimal("10")),
                new Delta(SubTransactionType.ODA, DELIVERY, new BigDecimal("-15")));

        MoneyState notCredited = new MoneyState(ShipmentStatus.DISPATCHED, false, true, false, false, new BigDecimal("500"),
                false, new BigDecimal("40"), false, new BigDecimal("10"), new BigDecimal("25"), new BigDecimal("15"));
        MoneyState notCreditedAfter = new MoneyState(ShipmentStatus.DISPATCHED, false, true, false, false, new BigDecimal("500"),
                false, new BigDecimal("90"), false, new BigDecimal("90"), new BigDecimal("90"), new BigDecimal("90"));
        assertThat(ShipmentMoneyPlanner.deltas(notCredited, notCreditedAfter, BOOKING, DELIVERY)).isEmpty();
    }
}
