package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository.BillRef;
import com.courier.shared.company.CompanyContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tries again what can be tried again: bills whose GSP could not be reached, and bills whose
 * call never ran or never finished because the server stopped. Which ones is decided by
 * {@code next_retry_at}, so a bill a person must look at is never touched.
 *
 * <p>Runs with no company bound, so the query spans companies; each bill is then handled inside
 * its own company, the same shape as {@code RechargeReconciliationJob}.
 */
@Slf4j
@Component
public class EwayBillRecoveryJob {

    /** Calls in one run. */
    private static final int CALLS = 50;
    /** More are read than called, so one company's outage cannot fill every run. */
    private static final int BATCH = 500;

    private final EwayBillRepository repository;
    private final EwayBillGspWorker worker;
    private final EwayBillDispatchRecorder dispatchRecorder;
    private final Executor executor;
    private final AtomicBoolean busy = new AtomicBoolean();

    public EwayBillRecoveryJob(EwayBillRepository repository, EwayBillGspWorker worker,
                               EwayBillDispatchRecorder dispatchRecorder,
                               @Qualifier("ewayBillExecutor") Executor executor) {
        this.repository = repository;
        this.worker = worker;
        this.dispatchRecorder = dispatchRecorder;
        this.executor = executor;
    }

    @Scheduled(fixedDelayString = "300000", initialDelayString = "120000")
    public void recover() {
        // The calls may take minutes, and every scheduled job shares one thread.
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    run();
                } finally {
                    busy.set(false);
                }
            });
        } catch (RuntimeException e) {
            busy.set(false);
            throw e;
        }
    }

    private void run() {
        try {
            dispatchRecorder.finishLeftOver();
        } catch (Exception e) {
            log.error("Left-over dispatches could not be read", e);
        }
        List<BillRef> due = repository.findDueForRecovery(Instant.now(), PageRequest.of(0, BATCH));
        Set<UUID> unreachable = new HashSet<>();
        int handled = 0;
        for (BillRef bill : due) {
            if (handled == CALLS) {
                break;
            }
            if (unreachable.contains(bill.companyId())) {
                continue;
            }
            handled++;
            try {
                CompanyContext.runAs(bill.companyId(), () -> {
                    if (gspIsDown(worker.recover(bill.companyId(), bill.billId()))) {
                        unreachable.add(bill.companyId());
                    }
                });
            } catch (Exception e) {
                log.error("E-Way Bill {} in company {} could not be recovered", bill.billId(), bill.companyId(), e);
            }
        }
        if (!due.isEmpty()) {
            log.info("E-Way Bill recovery: {} of {} due bill(s) handled", handled, due.size());
        }
    }

    /** No answer and tried again later: the company's other bills would only wait for the same timeout. */
    private static boolean gspIsDown(EwayBill bill) {
        return bill != null && bill.getNextRetryAt() != null
                && (bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.UNAVAILABLE
                        || bill.getLastAttemptOutcome() == EwayBillAttemptOutcome.UNKNOWN);
    }
}
