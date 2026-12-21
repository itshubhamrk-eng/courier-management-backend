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
    private final EwayBillDispatchRecorder recorder = mock(EwayBillDispatchRecorder.class);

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

        new EwayBillRecoveryJob(repository, worker, recorder, Runnable::run).recover();

        assertThat(bound).containsExactly(first.companyId(), second.companyId());
        assertThat(CompanyContext.isSet()).isFalse();
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findDueForRecovery(any(), page.capture());
        assertThat(page.getValue().getPageSize()).isGreaterThan(50);
    }

    private static com.courier.modules.ewaybill.domain.EwayBill ended(
            com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome outcome) {
        var bill = new com.courier.modules.ewaybill.domain.EwayBill();
        bill.setLastAttemptOutcome(outcome);
        if (outcome != com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.SUCCESS) {
            bill.setNextRetryAt(java.time.Instant.now().plusSeconds(60));
        }
        return bill;
    }

    @Test
    void aCompanyWhoseGspIsDownIsLeftForTheNextRun() {
        UUID down = UUID.randomUUID();
        UUID up = UUID.randomUUID();
        List<BillRef> due = new ArrayList<>();
        for (int i = 0; i < 60; i++) due.add(new BillRef(down, UUID.randomUUID()));
        for (int i = 0; i < 60; i++) due.add(new BillRef(up, UUID.randomUUID()));
        when(repository.findDueForRecovery(any(), any())).thenReturn(due);
        when(worker.recover(org.mockito.ArgumentMatchers.eq(down), any())).thenReturn(
                ended(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.UNAVAILABLE));
        when(worker.recover(org.mockito.ArgumentMatchers.eq(up), any())).thenReturn(
                ended(com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome.SUCCESS));

        new EwayBillRecoveryJob(repository, worker, recorder, Runnable::run).recover();

        verify(worker, org.mockito.Mockito.times(1)).recover(org.mockito.ArgumentMatchers.eq(down), any());
        verify(worker, org.mockito.Mockito.times(49)).recover(org.mockito.ArgumentMatchers.eq(up), any());
    }

    @Test
    void callsRunOffTheSchedulerThreadAndNeverTwiceAtOnce() {
        List<Runnable> queued = new ArrayList<>();
        EwayBillRecoveryJob job = new EwayBillRecoveryJob(repository, worker, recorder, queued::add);

        job.recover();
        job.recover();
        assertThat(queued).as("the first run has not ended").hasSize(1);
        org.mockito.Mockito.verifyNoInteractions(repository);

        queued.get(0).run();
        job.recover();
        assertThat(queued).hasSize(2);
    }

    @Test
    void leftOverDispatchesAreFinishedFirstAndCannotStopTheRun() {
        BillRef bill = new BillRef(UUID.randomUUID(), UUID.randomUUID());
        when(repository.findDueForRecovery(any(), any())).thenReturn(List.of(bill));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom")).when(recorder).finishLeftOver();

        new EwayBillRecoveryJob(repository, worker, recorder, Runnable::run).recover();

        verify(recorder).finishLeftOver();
        verify(worker).recover(bill.companyId(), bill.billId());
    }
}
