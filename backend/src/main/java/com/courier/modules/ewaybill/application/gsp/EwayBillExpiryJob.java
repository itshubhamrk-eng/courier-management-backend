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
 * Marks bills {@code EXPIRED} once their validity, and the 8 hours in which it could still be
 * extended, have passed. Only for companies with a GSP account enabled, and only where the
 * validity is known.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EwayBillExpiryJob {

    private static final int BATCH = 500;

    private final EwayBillRepository repository;
    private final EwayBillGspWorker worker;

    @Scheduled(cron = "0 10 * * * *")
    public void expire() {
        List<BillRef> past = repository.findPastValidity(
                Instant.now().minus(EwayBillGspWorker.EXTENSION_WINDOW), PageRequest.of(0, BATCH));
        for (BillRef bill : past) {
            try {
                CompanyContext.runAs(bill.companyId(), () -> worker.expire(bill.companyId(), bill.billId()));
            } catch (Exception e) {
                log.error("E-Way Bill {} in company {} could not be marked expired", bill.billId(), bill.companyId(), e);
            }
        }
        if (!past.isEmpty()) {
            log.info("E-Way Bill expiry: {} bill(s) past their validity", past.size());
        }
    }
}
