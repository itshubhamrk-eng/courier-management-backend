package com.courier.modules.customerpricing.application;

import com.courier.modules.customerpricing.application.PricingZoneCopyService.CopyResult;
import com.courier.shared.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Copies one customer's pricing setup to several customers. Deliberately NOT transactional: each
 * target goes through the {@link PricingZoneCopyService} proxy and so gets its own transaction, which
 * keeps every target all-or-nothing while one refused target never blocks the others.
 */
@Service
@RequiredArgsConstructor
public class PricingZoneCopyFanOut {

    private final PricingZoneCopyService copyService;

    /** Business refusals (clashes, wrong customer type, unknown customer) are reported per target; anything else propagates. */
    public List<TargetOutcome> copyToEach(UUID sourceCustomerId, List<UUID> targetCustomerIds) {
        List<TargetOutcome> outcomes = new ArrayList<>();
        for (UUID target : new LinkedHashSet<>(targetCustomerIds)) {
            try {
                outcomes.add(new TargetOutcome(target, copyService.copy(sourceCustomerId, target), null));
            } catch (ApiException e) {
                outcomes.add(new TargetOutcome(target, null, e.getMessage()));
            }
        }
        return outcomes;
    }

    public record TargetOutcome(UUID targetCustomerId, CopyResult result, String error) {
        public boolean copied() {
            return result != null;
        }
    }
}
