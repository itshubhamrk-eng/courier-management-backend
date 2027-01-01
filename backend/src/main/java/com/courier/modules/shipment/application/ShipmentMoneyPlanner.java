package com.courier.modules.shipment.application;

import com.courier.modules.finance.domain.SubTransactionType;
import com.courier.modules.shipment.domain.ShipmentStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Works out how a shipment edit moves money. For every wallet entry a shipment can carry
 * (booking debit, TO_PAY, COD, booking commission, DRS / delivery-weight / ODA credits) it
 * computes what that entry is worth before the edit and after it, under the same rules the
 * normal flow posts it by, and returns the differences. The wallet then posts only those
 * differences ({@code WalletService.repostShipment}), so an edit never re-posts what did not change.
 *
 * <p>Only entries that are already due move: a TO_PAY shipment still on the road owes nothing
 * yet, and a commission not yet credited is left for the normal flow to credit at the new figure.
 */
public final class ShipmentMoneyPlanner {

    private ShipmentMoneyPlanner() {
    }

    /** The money-relevant facts of a shipment at one moment. */
    public record MoneyState(
            ShipmentStatus status,
            /** True when the shipment sits at (or has passed) its delivery branch. */
            boolean atDeliveryBranch,
            boolean collectAtBooking,
            boolean toPay,
            boolean cashOnDelivery,
            BigDecimal netAmount,
            boolean bookingCommissionCredited,
            BigDecimal bookingCommission,
            boolean deliveryCreditsCredited,
            BigDecimal drsCharge,
            BigDecimal deliveryWeightCommission,
            BigDecimal odaCharge) {
    }

    /** One entry to move: {@code amount} more (positive) or less (negative) of {@code category}. */
    public record Delta(SubTransactionType category, UUID branchId, BigDecimal amount) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Delta d && category == d.category && Objects.equals(branchId, d.branchId)
                    && amount.compareTo(d.amount) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(category, branchId, amount.stripTrailingZeros());
        }
    }

    private static final Set<ShipmentStatus> TO_PAY_DUE =
            Set.of(ShipmentStatus.OUT_FOR_DELIVERY, ShipmentStatus.DELIVERED, ShipmentStatus.RETURNED);

    /** Commission-type entries: the booking branch's commission and the delivery branch's credits. */
    private static final Set<SubTransactionType> COMMISSION_ENTRIES = Set.of(
            SubTransactionType.COM, SubTransactionType.DRS, SubTransactionType.DWC, SubTransactionType.ODA);

    /**
     * As {@link #deltas(MoneyState, MoneyState, UUID, UUID)}; with {@code commissionFrozen} (a TBB
     * shipment on either side of the edit) commission entries do not move at all: a TBB shipment
     * earns none going forward, and what an old one was already credited is never reversed.
     */
    public static List<Delta> deltas(MoneyState before, MoneyState after, UUID bookingBranchId, UUID deliveryBranchId,
                                     boolean commissionFrozen) {
        List<Delta> all = deltas(before, after, bookingBranchId, deliveryBranchId);
        return commissionFrozen
                ? all.stream().filter(d -> !COMMISSION_ENTRIES.contains(d.category())).toList()
                : all;
    }

    public static List<Delta> deltas(MoneyState before, MoneyState after, UUID bookingBranchId, UUID deliveryBranchId) {
        List<Delta> out = new ArrayList<>();
        add(out, SubTransactionType.SBK, bookingBranchId, bookingDebit(before), bookingDebit(after));
        add(out, SubTransactionType.TPY, deliveryBranchId, toPay(before), toPay(after));
        add(out, SubTransactionType.COD, deliveryBranchId, cod(before), cod(after));
        add(out, SubTransactionType.COM, bookingBranchId, commission(before), commission(after));
        add(out, SubTransactionType.DRS, deliveryBranchId, credit(before, before.drsCharge()), credit(after, after.drsCharge()));
        add(out, SubTransactionType.DWC, deliveryBranchId,
                credit(before, before.deliveryWeightCommission()), credit(after, after.deliveryWeightCommission()));
        add(out, SubTransactionType.ODA, deliveryBranchId, credit(before, before.odaCharge()), credit(after, after.odaCharge()));
        return out;
    }

    private static void add(List<Delta> out, SubTransactionType category, UUID branchId, BigDecimal before, BigDecimal after) {
        BigDecimal delta = after.subtract(before);
        if (delta.signum() != 0) {
            out.add(new Delta(category, branchId, delta));
        }
    }

    private static BigDecimal bookingDebit(MoneyState s) {
        return s.collectAtBooking() ? nz(s.netAmount()) : BigDecimal.ZERO;
    }

    private static BigDecimal toPay(MoneyState s) {
        boolean due = TO_PAY_DUE.contains(s.status()) || (s.status() == ShipmentStatus.IN_SCAN && s.atDeliveryBranch());
        return s.toPay() && due ? nz(s.netAmount()) : BigDecimal.ZERO;
    }

    private static BigDecimal cod(MoneyState s) {
        return s.cashOnDelivery() && s.status() == ShipmentStatus.DELIVERED ? nz(s.netAmount()) : BigDecimal.ZERO;
    }

    private static BigDecimal commission(MoneyState s) {
        return s.bookingCommissionCredited() ? nz(s.bookingCommission()) : BigDecimal.ZERO;
    }

    private static BigDecimal credit(MoneyState s, BigDecimal amount) {
        return s.deliveryCreditsCredited() ? nz(amount) : BigDecimal.ZERO;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
