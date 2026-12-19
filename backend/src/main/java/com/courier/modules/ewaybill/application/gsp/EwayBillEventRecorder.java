package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillEvent;
import com.courier.modules.ewaybill.domain.EwayBillEventRepository;
import com.courier.modules.ewaybill.domain.EwayBillOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** Writes one {@code eway_bill_events} row in its own transaction, so it survives whatever happens next. */
@Slf4j
@Component
@RequiredArgsConstructor
public class EwayBillEventRecorder {

    private final EwayBillEventRepository repository;
    private final EwayBillPayloadMasker masker;

    public record Call(UUID companyId, UUID ewayBillId, EwayBillOperation operation, UUID requestId,
                       String providerName, String gstin, EwayBillAttemptOutcome outcome, String message,
                       Object request, Object response, long durationMs, Instant attemptedAt) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Call call) {
        try {
            EwayBillEvent event = EwayBillEvent.builder()
                    .ewayBillId(call.ewayBillId())
                    .operation(call.operation())
                    .requestId(call.requestId())
                    .providerName(truncate(call.providerName(), 30))
                    .gstin(call.gstin())
                    .outcome(call.outcome())
                    .message(truncate(call.message(), 1000))
                    .requestPayload(masker.toMaskedJson(call.request()))
                    .responsePayload(masker.toMaskedJson(call.response()))
                    .durationMs(call.durationMs())
                    .attemptedAt(call.attemptedAt())
                    .build();
            event.setCompanyId(call.companyId());
            repository.save(event);
        } catch (Exception e) {
            // The call log must never fail the call it describes.
            log.error("Could not write the E-Way Bill call log for bill {} ({} {}): {}", call.ewayBillId(),
                    call.operation(), call.outcome(), e.getClass().getSimpleName());
        }
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
