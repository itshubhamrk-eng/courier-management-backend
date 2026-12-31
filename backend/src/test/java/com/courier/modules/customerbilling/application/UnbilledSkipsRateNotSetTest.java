package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.domain.BillingFirmRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A "Rate Not Setup" shipment is held back from customer invoices until it is priced — it would
 *  otherwise be billed at zero. */
class UnbilledSkipsRateNotSetTest {

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("unbilled bookings leave out shipments still waiting for their rate")
    void unbilledSkipsRateNotSet() {
        CompanyContext.setCompanyId(UUID.randomUUID());
        CustomerInvoiceGenerator generator = new CustomerInvoiceGenerator(mock(CustomerInvoiceRepository.class),
                mock(CustomerInvoiceLineRepository.class), mock(BillingFirmRepository.class), mock(AuditService.class));
        EntityManager em = mock(EntityManager.class);
        Query query = mock(Query.class);
        when(em.createNativeQuery(anyString())).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(java.util.Collections.singletonList((Object) new Object[] {"9876543210", "TBB", "ACTIVE", "MONTHLY"}),
                List.of());
        ReflectionTestUtils.setField(generator, "em", em);

        generator.unbilled(UUID.randomUUID(), LocalDate.of(2026, 12, 31));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(em, atLeastOnce()).createNativeQuery(sql.capture());
        assertThat(sql.getAllValues().get(sql.getAllValues().size() - 1)).contains("s.rate_not_set = 0");
    }
}
