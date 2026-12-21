package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.EwayBillService.DispatchDetails;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import com.courier.modules.ewaybill.domain.VehicleNumber;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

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

    private final EwayBillRepository repository;
    private final EwayBillProviderResolver resolver;
    private final TransactionTemplate tx;

    public EwayBillDispatchRecorder(EwayBillRepository repository, EwayBillProviderResolver resolver,
                                    PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.resolver = resolver;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** @return the bills whose Part-B can be sent now */
    public List<UUID> record(UUID companyId, Collection<UUID> shipmentIds, DispatchDetails details) {
        // Without a GSP a GENERATED bill was made by hand on the portal, and its vehicle is
        // updated there too. Sending Part-B could only turn a valid bill FAILED.
        boolean noProvider = resolver.hasNoProvider(companyId);

        Map<UUID, UUID> current = new LinkedHashMap<>();
        // Newest first, so the first live row of a shipment is its current bill.
        repository.findAllByShipmentIdInWithinCompany(shipmentIds, companyId).stream()
                .filter(b -> b.getStatus() != EwayBillStatus.CANCELLED)
                .forEach(b -> current.putIfAbsent(b.getShipmentId(), b.getId()));

        List<UUID> ready = new ArrayList<>();
        for (UUID billId : current.values()) {
            try {
                if (recordOne(companyId, billId, details, noProvider)) {
                    ready.add(billId);
                }
            } catch (Exception e) {
                log.error("Vehicle {} could not be stored on E-Way Bill {} in company {}: {}",
                        details.vehicleNumber(), billId, companyId, e.getClass().getSimpleName(), e);
            }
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
        if (bill == null || (bill.getValidUntil() != null && !bill.getValidUntil().isAfter(Instant.now()))) {
            return false;
        }
        String vehicle = noProvider ? details.vehicleNumber() : VehicleNumber.normalize(details.vehicleNumber());
        boolean sameVehicle = Objects.equals(VehicleNumber.normalize(bill.getVehicleNumber()),
                VehicleNumber.normalize(vehicle));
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
}
