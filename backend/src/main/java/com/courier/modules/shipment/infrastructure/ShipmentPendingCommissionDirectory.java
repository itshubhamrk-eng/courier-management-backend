package com.courier.modules.shipment.infrastructure;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.finance.domain.PendingCommissionPort;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Answers Finance's pending-commission question, backed by {@code shipments} and {@code
 * shipment_charges}. Same seam as {@code CompanyBranchDirectory}: Finance owns {@link
 * PendingCommissionPort}, this module supplies the adapter — direct repository reads, no
 * {@code @PreAuthorize}, because the caller's own endpoint already authorised the read this
 * composes into.
 *
 * <p>Mirrors {@code ShipmentServiceImpl.eligibleBranchCommission} exactly (same two charge
 * lines, same {@code instantCommission} gate) so a shipment's pending figure here and its
 * eventual credited amount there never disagree.
 */
@Component
@RequiredArgsConstructor
public class ShipmentPendingCommissionDirectory implements PendingCommissionPort {

    /** Statuses a collect-at-booking shipment sits in before {@code IN_SCAN} at its own
     *  final delivery branch — the status {@code scanOneIn}'s {@code finalDestination}
     *  branch moves it to and fires {@code InScanCommissionEarned} from. */
    private static final Set<ShipmentStatus> PRE_INSCAN =
            EnumSet.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED,
                    ShipmentStatus.DISPATCHED);

    /** Every status short of {@code DELIVERED} — where a collect-at-delivery shipment's
     *  commission fires. Superset of {@link #PRE_INSCAN}, queried once and filtered
     *  twice below rather than two separate repository calls. */
    private static final Set<ShipmentStatus> PRE_DELIVERY =
            EnumSet.of(ShipmentStatus.BOOKED, ShipmentStatus.READY_FOR_MANIFEST, ShipmentStatus.MANIFEST_CREATED,
                    ShipmentStatus.DISPATCHED, ShipmentStatus.IN_SCAN, ShipmentStatus.OUT_FOR_DELIVERY);

    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final BranchService branchService;
    private final PaymentModeService paymentModeService;
    private final com.courier.modules.company.application.CompanySettingsService companySettingsService;

    @Override
    @Transactional(readOnly = true)
    public PendingCommission pendingCommissionFor(UUID bookingBranchId, UUID companyId) {
        if (bookingBranchId == null || companyId == null
                || !branchService.instantCommissionOf(bookingBranchId)) {
            return PendingCommission.ZERO;
        }

        List<Shipment> open = shipmentRepository.findAllByCompanyIdAndBookingBranchIdAndStatusIn(
                companyId, bookingBranchId, PRE_DELIVERY);
        if (open.isEmpty()) {
            return PendingCommission.ZERO;
        }

        Map<UUID, ShipmentCharge> charges = chargeRepository
                .findByShipmentIdIn(open.stream().map(Shipment::getId).toList()).stream()
                .collect(Collectors.toMap(ShipmentCharge::getShipmentId, c -> c));
        Map<UUID, PaymentMode> paymentModes = open.stream()
                .map(Shipment::getPaymentModeId).distinct()
                .collect(Collectors.toMap(id -> id, paymentModeService::getById));

        String trigger = companySettingsService.get().getCommissionCreditTrigger();
        boolean onDelivery = "DELIVERED".equals(trigger);
        boolean atHub = "HUB_IN_SCAN".equals(trigger);
        // A TBB shipment earns no commission, so it is never pending (owner rule, 2027-01-01).
        List<Shipment> earning = open.stream()
                .filter(s -> !PaymentMode.isTbb(paymentModes.get(s.getPaymentModeId())))
                .toList();
        BigDecimal bookingPending = earning.stream()
                .filter(s -> s.getBookingCommissionCreditedAt() == null)
                .filter(s -> PRE_INSCAN.contains(s.getStatus()))
                .filter(s -> !onDelivery)
                .filter(s -> atHub || paymentModes.get(s.getPaymentModeId()).isCollectAtBooking())
                .map(s -> commissionOf(charges.get(s.getId())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal deliveryPending = earning.stream()
                .filter(s -> s.getBookingCommissionCreditedAt() == null)
                .filter(s -> onDelivery || (!atHub && paymentModes.get(s.getPaymentModeId()).isCollectAtDelivery()))
                .map(s -> commissionOf(charges.get(s.getId())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new PendingCommission(bookingPending, deliveryPending);
    }

    private static BigDecimal commissionOf(ShipmentCharge charge) {
        if (charge == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal onFreight = charge.getCommissionOnBasicFreight();
        BigDecimal onOther = charge.getBranchCommissionOnOtherAmount();
        return (onFreight == null ? BigDecimal.ZERO : onFreight)
                .add(onOther == null ? BigDecimal.ZERO : onOther);
    }
}
