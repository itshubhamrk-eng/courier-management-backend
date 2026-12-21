package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository.BillRef;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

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
@RequiredArgsConstructor
public class EwayBillRecoveryJob {

    private static final int BATCH = 50;

    private final EwayBillRepository repository;
    private final EwayBillGspWorker worker;

    @Scheduled(fixedDelayString = "300000", initialDelayString = "120000")
    public void recover() {
        List<BillRef> due = repository.findDueForRecovery(Instant.now(), PageRequest.of(0, BATCH));
        for (BillRef bill : due) {
            try {
                CompanyContext.runAs(bill.companyId(), () -> {
                    worker.recover(bill.companyId(), bill.billId());
                });
            } catch (Exception e) {
                log.error("E-Way Bill {} in company {} could not be recovered", bill.billId(), bill.companyId(), e);
            }
        }
        if (!due.isEmpty()) {
            log.info("E-Way Bill recovery: {} due bill(s) handled", due.size());
        }
    }
}
