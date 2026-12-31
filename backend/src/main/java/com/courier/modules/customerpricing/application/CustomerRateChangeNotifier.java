package com.courier.modules.customerpricing.application;

import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Tells the rest of the server that a TBB customer rate changed, as {@link CustomerRatesChanged}.
 * Inside a transaction it is published once per company however many rows change (an Excel
 * import saves hundreds); the listeners themselves run after commit.
 */
@Component
@RequiredArgsConstructor
public class CustomerRateChangeNotifier {

    private static final Object KEY = CustomerRateChangeNotifier.class;

    private final ApplicationEventPublisher publisher;

    public void ratesChanged() {
        UUID companyId = CompanyContext.getCompanyId().orElse(null);
        if (companyId == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            @SuppressWarnings("unchecked")
            Set<UUID> published = (Set<UUID>) TransactionSynchronizationManager.getResource(KEY);
            if (published == null) {
                Set<UUID> fresh = new HashSet<>();
                TransactionSynchronizationManager.bindResource(KEY, fresh);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        TransactionSynchronizationManager.unbindResourceIfPossible(KEY);
                    }
                });
                published = fresh;
            }
            if (!published.add(companyId)) {
                return;
            }
        }
        publisher.publishEvent(new CustomerRatesChanged(companyId));
    }
}
