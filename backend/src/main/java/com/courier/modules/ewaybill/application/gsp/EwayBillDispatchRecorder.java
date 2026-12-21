package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.EwayBillService.DispatchDetails;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillDispatch;
import com.courier.modules.ewaybill.domain.EwayBillDispatchRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.ewaybill.domain.VehicleNumber;
import com.courier.shared.company.CompanyContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Writes the dispatched vehicle onto each shipment's current bill, whatever stage the bill has
 * reached, so a vehicle is never lost because Part-A was still running or an earlier Part-B
 * failed. Runs after the dispatch has committed, one transaction per bill: nothing here can
 * undo a dispatch. The caller binds the company.
 */
@Slf4j
@Component
public class EwayBillDispatchRecorder {

    private static final int ATTEMPTS = 3;
    private static final int LEFT_OVER_BATCH = 100;
    private static final Duration GIVE_UP_AFTER = Duration.ofDays(1);

    private final EwayBillRepository repository;
    private final EwayBillDispatchRepository dispatches;
    private final EwayBillProviderResolver resolver;
    private final TransactionTemplate tx;

    public EwayBillDispatchRecorder(EwayBillRepository repository, EwayBillDispatchRepository dispatches,
                                    EwayBillProviderResolver resolver,
                                    PlatformTransactionManager transactionManager) {
        this.dispatches = dispatches;
        this.repository = repository;
        this.resolver = resolver;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Written with the dispatch itself, so the vehicle is not lost if the server stops right after. */
    public UUID remember(UUID companyId, Collection<UUID> shipmentIds, DispatchDetails details) {
        EwayBillDispatch row = EwayBillDispatch.builder().fromBranchId(details.fromBranchId())
                .vehicleNumber(details.vehicleNumber()).transportMode(details.transportMode())
                .shipmentIds(EwayBillDispatch.join(shipmentIds)).build();
        row.setCompanyId(companyId);
        dispatches.save(row);
        return row.getId();
    }

    /** Finishes dispatches whose vehicle never reached the bills. The recovery job sends Part-B afterwards. */
    public void finishLeftOver() {
        Instant now = Instant.now();
        for (EwayBillDispatch row : dispatches.findLeftOver(now.minus(EwayBillGspWorker.RECOVER_AFTER),
                PageRequest.of(0, LEFT_OVER_BATCH))) {
            try {
                CompanyContext.runAs(row.getCompanyId(), () -> {
                    if (row.getCreatedAt().isBefore(now.minus(GIVE_UP_AFTER))) {
                        // The shipments may be on another vehicle by now.
                        log.error("Vehicle {} dispatched at {} never reached its E-Way Bills in company {}",
                                row.getVehicleNumber(), row.getCreatedAt(), row.getCompanyId());
                        forget(row.getCompanyId(), row.getId());
                        return;
                    }
                    record(row.getCompanyId(), row.shipments(), new DispatchDetails(row.getVehicleNumber(),
                            row.getTransportMode(), row.getFromBranchId()), row.getId());
                });
            } catch (Exception e) {
                log.error("Left-over dispatch {} in company {} could not be finished", row.getId(),
                        row.getCompanyId(), e);
            }
        }
    }

    private void forget(UUID companyId, UUID rememberedAs) {
        if (rememberedAs != null) {
            tx.executeWithoutResult(status -> dispatches.remove(rememberedAs, companyId));
        }
    }

    /**
     * @param rememberedAs what {@link #remember} returned; removed once every bill has the vehicle
     * @return the bills whose Part-B can be sent now
     */
    public List<UUID> record(UUID companyId, Collection<UUID> shipmentIds, DispatchDetails details,
                             UUID rememberedAs) {
        // Without a GSP a GENERATED bill was made by hand on the portal, and its vehicle is
        // updated there too. Sending Part-B could only turn a valid bill FAILED.
        boolean noProvider = resolver.hasNoProvider(companyId);

        Map<UUID, UUID> current = new LinkedHashMap<>();
        // Newest first, so the first live row of a shipment is its current bill.
        repository.findAllByShipmentIdInWithinCompany(shipmentIds, companyId).stream()
                .filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                .forEach(b -> current.putIfAbsent(b.getShipmentId(), b.getId()));

        List<UUID> ready = new ArrayList<>();
        boolean allStored = true;
        for (UUID billId : current.values()) {
            try {
                if (recordOne(companyId, billId, details, noProvider)) {
                    ready.add(billId);
                }
            } catch (Exception e) {
                allStored = false;
                log.error("Vehicle {} could not be stored on E-Way Bill {} in company {}: {}",
                        details.vehicleNumber(), billId, companyId, e.getClass().getSimpleName(), e);
            }
        }
        if (allStored) {
            forget(companyId, rememberedAs);
        }
        return ready;
    }

    private boolean recordOne(UUID companyId, UUID billId, DispatchDetails details, boolean noProvider) {
        for (int attempt = 1; ; attempt++) {
            try {
                return Boolean.TRUE.equals(tx.execute(status -> apply(companyId, billId, details, noProvider)));
            } catch (OptimisticLockingFailureException e) {
                // A provider call finished on this bill at the same moment: read it again.
                if (attempt == ATTEMPTS) throw e;
            }
        }
    }

    private boolean apply(UUID companyId, UUID billId, DispatchDetails details, boolean noProvider) {
        EwayBill bill = repository.findByIdWithinCompany(billId, companyId).orElse(null);
        if (bill == null) {
            return false;
        }
        String vehicle = noProvider ? details.vehicleNumber() : VehicleNumber.normalize(details.vehicleNumber());
        boolean sameVehicle = Objects.equals(VehicleNumber.normalize(bill.getVehicleNumber()),
                VehicleNumber.normalize(vehicle));
        if (bill.partAGenerated() && (bill.getStatus() == EwayBillStatus.EXPIRED
                || (bill.getValidUntil() != null && !bill.getValidUntil().isAfter(Instant.now())))) {
            if (!noProvider && (!sameVehicle || bill.getStatus() == EwayBillStatus.EXPIRED)) {
                keepAfterValidity(bill, vehicle, details);
            }
            return false;
        }
        boolean sendNow = switch (bill.getStatus()) {
            case PART_A_GENERATED -> true;
            case PART_B_PENDING -> !noProvider;
            case GENERATED -> !noProvider && !sameVehicle;
            case FAILED -> !noProvider && bill.partAGenerated();
            default -> false;
        };
        boolean keepForLater = !noProvider && !bill.partAGenerated()
                && (bill.getStatus() == EwayBillStatus.PART_A_PENDING || bill.getStatus() == EwayBillStatus.FAILED);
        if (!sendNow && !keepForLater) {
            return false;
        }
        bill.setVehicleNumber(vehicle);
        bill.setTransportMode(details.transportMode());
        bill.setDispatchBranchId(details.fromBranchId());
        bill.setPartBWanted(true);
        if (sendNow) {
            // A running call keeps its claim; the worker sends the new vehicle when it ends. An
            // unanswered call for this same vehicle stays unanswered, so it is looked up first.
            boolean running = bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.IN_FLIGHT;
            if (!running && !sameVehicle) {
                bill.setLastAttemptOutcome(null);
            }
            bill.clearRetry();
            // Should the server stop before the call, the recovery job picks it up.
            bill.setNextRetryAt(Instant.now().plus(EwayBillGspWorker.RECOVER_AFTER));
            if (bill.getStatus() != EwayBillStatus.PART_B_PENDING) {
                bill.transitionTo(EwayBillStatus.PART_B_PENDING);
            }
        }
        repository.save(bill);
        return sendNow;
    }

    /** The government refuses a vehicle once the validity has ended, so a person must extend the bill first. */
    private void keepAfterValidity(EwayBill bill, String vehicle, DispatchDetails details) {
        bill.setVehicleNumber(vehicle);
        bill.setTransportMode(details.transportMode());
        bill.setDispatchBranchId(details.fromBranchId());
        bill.setPartBWanted(true);
        // An expired bill is replaced by a new one, which takes the vehicle with it. A running call
        // keeps its claim and sees the new vehicle when it ends.
        if (bill.getStatus() != EwayBillStatus.EXPIRED
                && bill.getLastAttemptOutcome() != EwayBillAttemptOutcome.IN_FLIGHT) {
            if (bill.getStatus() == EwayBillStatus.PART_A_GENERATED || bill.getStatus() == EwayBillStatus.GENERATED) {
                bill.transitionTo(EwayBillStatus.PART_B_PENDING);
            }
            if (bill.getStatus() == EwayBillStatus.PART_B_PENDING) {
                bill.transitionTo(EwayBillStatus.FAILED);
            }
            bill.setLastAttemptOutcome(null);
            bill.clearRetry();
            bill.setLastError("Vehicle " + vehicle + " was not sent: the bill's validity ended before the dispatch. "
                    + "Extend the bill within 8 hours of its end, then retry.");
        }
        repository.save(bill);
    }
}
