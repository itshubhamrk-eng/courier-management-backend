package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository.BillRef;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EwayBillExpiryJobTest {

    private final EwayBillRepository repository = mock(EwayBillRepository.class);
    private final EwayBillGspWorker worker = mock(EwayBillGspWorker.class);

    @Test
    void expiresEachBillInItsOwnCompany() {
        BillRef first = new BillRef(UUID.randomUUID(), UUID.randomUUID());
        BillRef second = new BillRef(UUID.randomUUID(), UUID.randomUUID());
        when(repository.findPastValidity(any(), any())).thenReturn(List.of(first, second));
        List<UUID> bound = new ArrayList<>();
        doAnswer(inv -> {
            bound.add(CompanyContext.requireCompanyId());
            if (bound.size() == 1) throw new IllegalStateException("boom");
            return null;
        }).when(worker).expire(any(), any());

        new EwayBillExpiryJob(repository, worker).expire();

        assertThat(bound).containsExactly(first.companyId(), second.companyId());
        ArgumentCaptor<Instant> before = ArgumentCaptor.forClass(Instant.class);
        verify(repository).findPastValidity(before.capture(), any());
        assertThat(Duration.between(before.getValue(), Instant.now())).isBetween(Duration.ofHours(8),
                Duration.ofHours(8).plusSeconds(5));
    }
}
