package com.courier.modules.shipment.application.event;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.application.command.BookingDebitCommand;
import com.courier.modules.finance.application.command.CommissionCreditCommand;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Debits the booking branch's wallet once a PREPAID shipment's own booking transaction has
 * committed — the brief's own "Debit wallet only after successful booking transaction",
 * and the "Booking debit seam" {@code MEMORY/modules/branch-wallet.md} left open for this
 * module to close.
 *
 * <p>AFTER_COMMIT and {@code REQUIRES_NEW}, the same shape
 * {@code finance.application.WalletProvisioningListener} uses: the shipment is already
 * durable when this runs, so a debit failure (an insufficient balance the pre-booking
 * check missed under a race, or a wallet that went INACTIVE mid-flight) cannot roll the
 * booking back. The shipment stays BOOKED, undebited; this is a real, logged gap in the
 * exact same shape the wallet-provisioning race already accepts, not swept under
 * "impossible" — see the module's own memory doc for the follow-up this implies.
 *
 * <p>Also credits branch commission, but on a separate event — {@link
 * ShipmentEvent.InScanCommissionEarned} for collect-at-booking shipments, fired once the
 * shipment is in-scanned at its own final delivery branch, not at booking time; or {@link
 * ShipmentEvent.DeliveryCommissionEarned} for collect-at-delivery (TO_PAY/COD) shipments,
 * fired once delivered since that's when payment is actually collected. See either event's
 * own javadoc for why.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShipmentBookingWalletListener {

    private final WalletService walletService;
    private final com.courier.modules.shipment.domain.ShipmentRepository shipmentRepository;

    // The shipment was stamped "commission credited" when the event was published; if the
    // wallet credit then fails, un-stamp it so the report shows it as pending again.
    private void clearStamp(java.util.UUID shipmentId, java.util.UUID companyId) {
        try {
            CompanyContext.runAs(companyId, () -> shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                    .ifPresent(s -> {
                        s.setBookingCommissionCreditedAt(null);
                        s.setBookingCommissionCreditedAmount(null);
                        shipmentRepository.save(s);
                    }));
        } catch (RuntimeException e) {
            log.error("Could not clear commission stamp on shipment {}", shipmentId, e);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.PrepaidBookingConfirmed event) {
        try {
            CompanyContext.runAs(event.companyId(), () -> walletService.debitForBooking(
                    new BookingDebitCommand(event.bookingBranchId(),
                            event.netAmount(), event.shipmentNumber(),
                            "Freight for shipment " + event.shipmentNumber(), event.onBehalf())));
        } catch (RuntimeException e) {
            log.error("Could not settle wallet debit for branch {}, shipment {} ({}); "
                    + "the shipment stays booked, undebited — reconcile manually",
                    event.bookingBranchId(), event.shipmentNumber(), event.shipmentId(), e);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.InScanCommissionEarned event) {
        try {
            CompanyContext.runAs(event.companyId(), () -> walletService.creditCommission(
                    new CommissionCreditCommand(event.bookingBranchId(),
                            event.branchCommission(), event.shipmentNumber(),
                            "Branch commission for shipment " + event.shipmentNumber())));
        } catch (RuntimeException e) {
            log.error("Could not settle commission credit for branch {}, shipment {} ({}); "
                    + "the shipment stays in-scanned, commission uncredited — reconcile manually",
                    event.bookingBranchId(), event.shipmentNumber(), event.shipmentId(), e);
            clearStamp(event.shipmentId(), event.companyId());
        }
    }

    // Same commission credit as InScanCommissionEarned's handler above, just triggered by
    // delivery instead of in-scan — see ShipmentEvent.DeliveryCommissionEarned's own doc for
    // why TO_PAY/COD shipments need this separate trigger.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(ShipmentEvent.DeliveryCommissionEarned event) {
        try {
            CompanyContext.runAs(event.companyId(), () -> walletService.creditCommission(
                    new CommissionCreditCommand(event.bookingBranchId(),
                            event.branchCommission(), event.shipmentNumber(),
                            "Branch commission for shipment " + event.shipmentNumber())));
        } catch (RuntimeException e) {
            log.error("Could not settle commission credit for branch {}, shipment {} ({}); "
                    + "the shipment stays delivered, commission uncredited — reconcile manually",
                    event.bookingBranchId(), event.shipmentNumber(), event.shipmentId(), e);
            clearStamp(event.shipmentId(), event.companyId());
        }
    }
}
