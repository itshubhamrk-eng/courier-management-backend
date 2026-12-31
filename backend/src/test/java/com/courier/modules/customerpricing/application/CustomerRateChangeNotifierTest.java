package com.courier.modules.customerpricing.application;

import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class CustomerRateChangeNotifierTest {

    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final CustomerRateChangeNotifier notifier = new CustomerRateChangeNotifier(publisher);

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.unbindResourceIfPossible(CustomerRateChangeNotifier.class);
        CompanyContext.clear();
    }

    @Test
    @DisplayName("an import saving many rates in one transaction publishes one change for the company")
    void oncePerTransaction() {
        UUID company = UUID.randomUUID();
        CompanyContext.setCompanyId(company);
        TransactionSynchronizationManager.initSynchronization();

        notifier.ratesChanged();
        notifier.ratesChanged();
        notifier.ratesChanged();

        verify(publisher, times(1)).publishEvent(new CustomerRatesChanged(company));
        // The once-per-transaction memory is dropped when the transaction ends.
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
        assertThat(TransactionSynchronizationManager.hasResource(CustomerRateChangeNotifier.class)).isFalse();
    }

    @Test
    @DisplayName("outside a transaction every change is published; with no company nothing is")
    void noTransaction() {
        notifier.ratesChanged();
        verifyNoInteractions(publisher);

        CompanyContext.setCompanyId(UUID.randomUUID());
        notifier.ratesChanged();
        notifier.ratesChanged();
        verify(publisher, times(2)).publishEvent(any(Object.class));
    }
}
