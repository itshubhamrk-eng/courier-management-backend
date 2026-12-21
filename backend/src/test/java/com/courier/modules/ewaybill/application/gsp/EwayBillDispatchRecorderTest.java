package com.courier.modules.ewaybill.application.gsp;

import com.courier.modules.ewaybill.application.EwayBillService.DispatchDetails;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.domain.EwayBill;
import com.courier.modules.ewaybill.domain.EwayBillAttemptOutcome;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.modules.ewaybill.domain.EwayBillStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EwayBillDispatchRecorderTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();
    private static final UUID REMEMBERED = UUID.randomUUID();
    private static final DispatchDetails DETAILS = new DispatchDetails("KA 01 CD 5678", "ROAD", UUID.randomUUID());

    @Mock private EwayBillRepository repository;
    @Mock private com.courier.modules.ewaybill.domain.EwayBillDispatchRepository dispatches;
    @Mock private EwayBillProviderResolver resolver;
    @Mock private PlatformTransactionManager transactionManager;

    private EwayBillDispatchRecorder recorder() {
        return new EwayBillDispatchRecorder(repository, dispatches, resolver, transactionManager);
    }

    private List<UUID> record(EwayBill bill) {
        bill.setId(UUID.randomUUID());
        bill.setShipmentId(SHIPMENT);
        bill.setCreatedAt(Instant.now());
        when(repository.findAllByShipmentIdInWithinCompany(any(), any())).thenReturn(List.of(bill));
        when(repository.findByIdWithinCompany(bill.getId(), COMPANY)).thenReturn(Optional.of(bill));
        return recorder().record(COMPANY, List.of(SHIPMENT), DETAILS, REMEMBERED);
    }

    @Test
    void recorderRetriesOnLockConflict() {
        when(repository.save(any(EwayBill.class)))
                .thenThrow(new ObjectOptimisticLockingFailureException(EwayBill.class, "x"))
                .thenAnswer(inv -> inv.getArgument(0));
        EwayBill bill = EwayBill.builder().status(EwayBillStatus.PART_A_PENDING).build();

        assertThat(record(bill)).isEmpty();

        assertThat(bill.getVehicleNumber()).isEqualTo("KA01CD5678");
        assertThat(bill.isPartBWanted()).isTrue();
        assertThat(bill.getDispatchBranchId()).isEqualTo(DETAILS.fromBranchId());
    }

    @Test
    void vehicleDispatchedAfterTheValidityEndedNeedsAPerson() {
        EwayBill lapsed = EwayBill.builder().status(EwayBillStatus.GENERATED).ewayBillNumber("123456789012")
                .vehicleNumber("MH12AB1234").validUntil(Instant.now().minusSeconds(60)).build();
        assertThat(record(lapsed)).as("the government would refuse it").isEmpty();
        assertThat(lapsed.getStatus()).isEqualTo(EwayBillStatus.FAILED);
        assertThat(lapsed.getVehicleNumber()).isEqualTo("KA01CD5678");
        assertThat(lapsed.isPartBWanted()).isTrue();
        assertThat(lapsed.getNextRetryAt()).isNull();
        assertThat(lapsed.getLastError()).contains("KA01CD5678").contains("validity ended").contains("Extend");

        EwayBill expired = EwayBill.builder().status(EwayBillStatus.EXPIRED).ewayBillNumber("123456789012")
                .validUntil(Instant.now().minusSeconds(60)).build();
        assertThat(record(expired)).isEmpty();
        assertThat(expired.getStatus()).isEqualTo(EwayBillStatus.EXPIRED);
        assertThat(expired.getVehicleNumber()).as("goes on the bill made after it").isEqualTo("KA01CD5678");
        assertThat(expired.isPartBWanted()).isTrue();
    }

    @Test
    void lapsedBillWithTheSameVehicleOrWithoutGspIsLeftAlone() {
        EwayBill same = EwayBill.builder().status(EwayBillStatus.GENERATED).ewayBillNumber("123456789012")
                .vehicleNumber("KA01CD5678").validUntil(Instant.now().minusSeconds(60)).build();
        assertThat(record(same)).isEmpty();
        when(resolver.hasNoProvider(COMPANY)).thenReturn(true);
        EwayBill typed = EwayBill.builder().status(EwayBillStatus.GENERATED).ewayBillNumber("123456789012")
                .vehicleNumber("MH12AB1234").validUntil(Instant.now().minusSeconds(60)).build();
        assertThat(record(typed)).isEmpty();
        verify(repository, never()).save(any());
    }

    @Test
    void rememberedDispatchIsRemovedOnlyOnceEveryBillHasTheVehicle() {
        EwayBill bill = EwayBill.builder().status(EwayBillStatus.PART_A_PENDING).build();
        when(repository.save(any(EwayBill.class))).thenThrow(new IllegalStateException("database gone"));
        record(bill);
        verify(dispatches, never()).remove(any(), any());

        org.mockito.Mockito.doAnswer(inv -> inv.getArgument(0)).when(repository).save(any(EwayBill.class));
        record(bill);
        verify(dispatches).remove(REMEMBERED, COMPANY);
    }

    @Test
    void leftOverDispatchIsFinishedInItsCompanyAndGivenUpAfterADay() {
        when(dispatches.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UUID id = recorder().remember(COMPANY, List.of(SHIPMENT), DETAILS);
        var saved = org.mockito.ArgumentCaptor.forClass(com.courier.modules.ewaybill.domain.EwayBillDispatch.class);
        verify(dispatches).save(saved.capture());
        var row = saved.getValue();
        assertThat(row.getId()).isEqualTo(id);
        assertThat(row.shipments()).containsExactly(SHIPMENT);
        row.setCompanyId(COMPANY);
        row.setCreatedAt(Instant.now().minusSeconds(600));
        EwayBill bill = EwayBill.builder().status(EwayBillStatus.GENERATED).ewayBillNumber("123456789012").build();
        bill.setId(UUID.randomUUID());
        bill.setShipmentId(SHIPMENT);
        when(repository.findAllByShipmentIdInWithinCompany(any(), any())).thenReturn(List.of(bill));
        when(repository.findByIdWithinCompany(bill.getId(), COMPANY)).thenAnswer(inv -> {
            assertThat(com.courier.shared.company.CompanyContext.requireCompanyId()).isEqualTo(COMPANY);
            return Optional.of(bill);
        });
        when(dispatches.findLeftOver(any(), any())).thenReturn(List.of(row));

        recorder().finishLeftOver();

        assertThat(bill.getVehicleNumber()).isEqualTo("KA01CD5678");
        assertThat(bill.getStatus()).isEqualTo(EwayBillStatus.PART_B_PENDING);
        assertThat(bill.getNextRetryAt()).as("the recovery job sends it").isNotNull();
        verify(dispatches).remove(id, COMPANY);

        bill.setVehicleNumber("MH12AB1234");
        row.setCreatedAt(Instant.now().minus(java.time.Duration.ofHours(25)));
        recorder().finishLeftOver();
        assertThat(bill.getVehicleNumber()).as("too old to be the current vehicle").isEqualTo("MH12AB1234");
        verify(dispatches, org.mockito.Mockito.times(2)).remove(id, COMPANY);
    }

    @Test
    void runningCallKeepsItsClaim() {
        EwayBill bill = EwayBill.builder().status(EwayBillStatus.PART_B_PENDING).ewayBillNumber("123456789012")
                .vehicleNumber("MH12AB1234").lastAttemptOutcome(EwayBillAttemptOutcome.IN_FLIGHT)
                .lastAttemptAt(Instant.now()).build();

        record(bill);

        assertThat(bill.getLastAttemptOutcome()).isEqualTo(EwayBillAttemptOutcome.IN_FLIGHT);
    }

    @Test
    void withoutGspOnlyPartAGeneratedIsSent() {
        when(resolver.hasNoProvider(COMPANY)).thenReturn(true);
        EwayBill pending = EwayBill.builder().status(EwayBillStatus.PART_A_PENDING).build();
        EwayBill failed = EwayBill.builder().status(EwayBillStatus.FAILED).ewayBillNumber("123456789012").build();
        EwayBill generated = EwayBill.builder().status(EwayBillStatus.PART_A_GENERATED)
                .ewayBillNumber("123456789012").build();

        assertThat(record(pending)).isEmpty();
        assertThat(record(failed)).isEmpty();
        verify(repository, never()).save(any());
        assertThat(pending.getVehicleNumber()).isNull();

        assertThat(record(generated)).containsExactly(generated.getId());
        assertThat(generated.getStatus()).isEqualTo(EwayBillStatus.PART_B_PENDING);
    }
}
