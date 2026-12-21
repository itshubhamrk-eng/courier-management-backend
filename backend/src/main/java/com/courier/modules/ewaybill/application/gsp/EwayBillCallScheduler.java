package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.shared.company.CompanyContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Runs E-Way Bill provider calls on a background thread once the booking / dispatch that
 * prepared them has committed. A rolled-back booking therefore never reaches the GSP, and
 * a slow GSP never holds a booking's transaction or its request thread.
 *
 * <p>If the server stops before a scheduled call runs, the bill stays pending; a person can
 * retry it (see {@code EwayBillServiceImpl.retry}).
 */
@Slf4j
@Component
public class EwayBillCallScheduler {

    private final EwayBillGspWorker worker;
    private final EwayBillDispatchRecorder dispatchRecorder;
    private final Executor executor;

    public EwayBillCallScheduler(EwayBillGspWorker worker, EwayBillDispatchRecorder dispatchRecorder,
                                 @Qualifier("ewayBillExecutor") Executor executor) {
        this.worker = worker;
        this.dispatchRecorder = dispatchRecorder;
        this.executor = executor;
    }

    public void partA(UUID companyId, UUID billId) {
        afterCommit(() -> run(companyId, List.of(billId), true));
    }

    /** Stores the vehicle on the shipments' bills once the dispatch commits, and sends it where it can be sent. */
    public void dispatched(UUID companyId, Collection<UUID> shipmentIds, EwayBillService.DispatchDetails details) {
        List<UUID> ids = List.copyOf(shipmentIds);
        // In the dispatch's own transaction: both are saved, or neither.
        UUID rememberedAs = dispatchRecorder.remember(companyId, ids, details);
        afterCommit(() -> {
            List<UUID> ready;
            try {
                ready = CompanyContext.runAs(companyId, () -> dispatchRecorder.record(companyId, ids, details, rememberedAs));
            } catch (Exception e) {
                log.error("Dispatched vehicle {} could not be stored on E-Way Bills in company {}: {}",
                        details.vehicleNumber(), companyId, e.getClass().getSimpleName(), e);
                return;
            }
            run(companyId, ready, false);
        });
    }

    private void run(UUID companyId, List<UUID> billIds, boolean partA) {
        for (UUID billId : billIds) {
            try {
                CompanyContext.runAs(companyId, () -> {
                    if (partA) worker.partA(companyId, billId);
                    else worker.partB(companyId, billId);
                });
            } catch (Exception e) {
                log.error("E-Way Bill {} {} call could not run: {}", billId, partA ? "Part-A" : "Part-B",
                        e.getClass().getSimpleName(), e);
            }
        }
    }

    private void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submit(task);
                }
            });
        } else {
            submit(task);
        }
    }

    private void submit(Runnable task) {
        try {
            executor.execute(task);
        } catch (Exception e) {
            log.error("E-Way Bill call could not be queued: {}", e.getClass().getSimpleName());
        }
    }
}
