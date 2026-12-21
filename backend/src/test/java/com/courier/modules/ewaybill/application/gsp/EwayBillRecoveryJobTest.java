package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillRepository.BillRef;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EwayBillRecoveryJobTest {

    private final EwayBillRepository repository = mock(EwayBillRepository.class);
    private final EwayBillGspWorker worker = mock(EwayBillGspWorker.class);

    @Test
    void eachBillRunsInItsOwnCompanyAndOneFailureStopsNothing() {
        BillRef first = new BillRef(UUID.randomUUID(), UUID.randomUUID());
        BillRef second = new BillRef(UUID.randomUUID(), UUID.randomUUID());
        when(repository.findDueForRecovery(any(), any())).thenReturn(List.of(first, second));
        List<UUID> bound = new ArrayList<>();
        when(worker.recover(any(), any())).thenAnswer(inv -> {
            bound.add(CompanyContext.requireCompanyId());
            if (bound.size() == 1) throw new IllegalStateException("boom");
            return null;
        });

        new EwayBillRecoveryJob(repository, worker).recover();

        assertThat(bound).containsExactly(first.companyId(), second.companyId());
        assertThat(CompanyContext.isSet()).isFalse();
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findDueForRecovery(any(), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(50);
    }
}
