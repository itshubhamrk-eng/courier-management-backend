package com.courier.modules.districtfreight.application;

import com.courier.modules.company.domain.BranchRateLevel;
import com.courier.modules.company.domain.BranchRateType;
import com.courier.modules.districtfreight.application.CpBoxRateService.SaveCommand;
import com.courier.modules.districtfreight.application.CpBoxRateService.UpsertOutcome;
import com.courier.modules.districtfreight.application.CpBoxRateService.View;
import com.courier.modules.districtfreight.domain.BranchLookupPort;
import com.courier.modules.districtfreight.domain.CpBoxRate;
import com.courier.modules.districtfreight.domain.CpBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.master.application.DistrictService;
import com.courier.modules.master.application.StateService;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.State;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import com.courier.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CpBoxRateServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CP = UUID.randomUUID();
    private static final UUID OTHER_CP = UUID.randomUUID();
    private static final UUID HUB = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID GOA = UUID.randomUUID();
    private static final UUID STATE = UUID.randomUUID();

    @Mock CpBoxRateRepository repository;
    @Mock BranchLookupPort branchLookup;
    @Mock DistrictLookupPort districtLookup;
    @Mock DistrictService districtService;
    @Mock StateService stateService;
    @Mock AuditService auditService;

    private CpBoxRateServiceImpl service;
    /** Stands in for the table, soft-deleted rows included. */
    private final List<CpBoxRate> table = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        service = new CpBoxRateServiceImpl(repository, branchLookup, districtLookup,
                districtService, stateService, auditService);
        // Still priced per kg: rates may be set up before the CP is switched to Per Box.
        stubBranch(CP, "CP", BranchRateType.PER_KG);
        stubBranch(OTHER_CP, "CP", BranchRateType.PER_BOX);
        stubBranch(HUB, "HUB", BranchRateType.PER_KG);
        stubDistrict(PUNE, "Pune");
        stubDistrict(GOA, "North Goa");
        State state = mock(State.class);
        when(state.getName()).thenReturn("Maharashtra");
        when(stateService.getById(STATE)).thenReturn(state);

        when(repository.lockBranch(any(), any())).thenReturn(Optional.of(new byte[16]));
        when(repository.saveAndFlush(any())).thenAnswer(i -> {
            CpBoxRate row = i.getArgument(0);
            if (!table.contains(row)) {
                table.add(row);
            }
            return row;
        });
        when(repository.findByBranchAndDistrict(any(), any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getBranchId().equals(i.getArgument(1))
                        && r.getDistrictId().equals(i.getArgument(2)))
                .toList());
        when(repository.findByBranch(any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getBranchId().equals(i.getArgument(1))).toList());
        when(repository.findByIdWithinCompany(any(), any())).thenAnswer(i -> live()
                .filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private Stream<CpBoxRate> live() {
        return table.stream().filter(r -> !r.isDeleted());
    }

    private void stubBranch(UUID id, String type, BranchRateType rateType) {
        when(branchLookup.findBranch(id, COMPANY)).thenReturn(Optional.of(new BranchLookupPort.BranchRef(
                id, type + "01", type, true, type, BranchRateLevel.values()[0], null, null, rateType)));
    }

    private void stubDistrict(UUID id, String name) {
        when(districtLookup.findDistrict(id))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(id, name, name, true)));
        District district = mock(District.class);
        when(district.getName()).thenReturn(name);
        when(district.getStateId()).thenReturn(STATE);
        when(districtService.getById(id)).thenReturn(district);
    }

    private static SaveCommand command(UUID branch, UUID district, String rate) {
        return new SaveCommand(branch, district, rate == null ? null : new BigDecimal(rate), null, null, null);
    }

    @Test
    void createDefaultsOda() {
        View view = service.create(command(CP, PUNE, "300"));

        assertThat(view.branchId()).isEqualTo(CP);
        assertThat(view.ratePerBox()).isEqualByComparingTo("300");
        assertThat(view.odaApplicable()).isTrue();
        assertThat(view.odaCharge()).isEqualTo(new BigDecimal("250.0000"));
        assertThat(view.districtName()).isEqualTo("Pune");
        assertThat(view.stateName()).isEqualTo("Maharashtra");
        assertThat(view.status()).isEqualTo("ACTIVE");
        assertThat(table).hasSize(1);
        verify(auditService).record(eq(AuditAction.CP_BOX_RATE_SAVED), eq("CpBoxRate"), any(), anyMap());
    }

    @Test
    void createLocksTheBranchBeforeCheckingForADuplicate() {
        service.create(command(CP, PUNE, "300"));

        InOrder order = inOrder(repository);
        order.verify(repository).lockBranch(COMPANY, CP);
        order.verify(repository).findByBranchAndDistrict(COMPANY, CP, PUNE);
        order.verify(repository).saveAndFlush(any());
    }

    @Test
    void createForNonCpIsRefused() {
        assertThatThrownBy(() -> service.create(command(HUB, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Box rates are only for CP branches.");
        assertThatThrownBy(() -> service.upsert(command(HUB, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Box rates are only for CP branches.");
        assertThatThrownBy(() -> service.requireBoxRateCp(HUB))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Box rates are only for CP branches.");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void unknownOrMissingBranchIsRefused() {
        assertThatThrownBy(() -> service.requireBoxRateCp(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.list(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.create(command(null, PUNE, "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessage("A CP branch is required.");
    }

    @Test
    void createRejectsBadAmountsAndDistricts() {
        for (String rate : new String[]{"0", "-1", "0.00001", "100000000", null}) {
            assertThatThrownBy(() -> service.create(command(CP, PUNE, rate)))
                    .isInstanceOf(BusinessRuleException.class);
        }
        assertThatThrownBy(() -> service.create(
                new SaveCommand(CP, PUNE, BigDecimal.TEN, true, new BigDecimal("-1"), null)))
                .isInstanceOf(BusinessRuleException.class).hasMessage("ODA charge cannot be negative.");
        assertThatThrownBy(() -> service.create(command(CP, UUID.randomUUID(), "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No such district");
        UUID closed = UUID.randomUUID();
        when(districtLookup.findDistrict(closed))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(closed, "OLD", "Old", false)));
        assertThatThrownBy(() -> service.create(command(CP, closed, "300")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("inactive");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void secondLiveRowForSameDistrictIsRefused() {
        service.create(command(CP, PUNE, "300"));

        assertThatThrownBy(() -> service.create(command(CP, PUNE, "350")))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate for this CP.");
        assertThat(table).hasSize(1);
        service.create(command(OTHER_CP, PUNE, "350")); // another CP has its own list
    }

    @Test
    void updateChangesTheRowAndRefusesBadEdits() {
        View pune = service.create(command(CP, PUNE, "300"));
        service.create(command(CP, GOA, "350"));

        View updated = service.update(pune.id(),
                new SaveCommand(CP, PUNE, new BigDecimal("310"), false, BigDecimal.ZERO, null));

        assertThat(updated.ratePerBox()).isEqualByComparingTo("310");
        assertThat(updated.odaApplicable()).isFalse();
        assertThatThrownBy(() -> service.update(pune.id(), command(CP, GOA, "310")))
                .isInstanceOf(DuplicateResourceException.class);
        assertThatThrownBy(() -> service.update(pune.id(), command(OTHER_CP, PUNE, "310")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A box rate cannot be moved to another CP.");
        assertThatThrownBy(() -> service.update(pune.id(),
                new SaveCommand(CP, PUNE, BigDecimal.TEN, null, null, 99L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void upsertUpdatesExistingAndKeepsStatus() {
        assertThat(service.upsert(command(CP, PUNE, "300"))).isEqualTo(UpsertOutcome.CREATED);
        CpBoxRate row = table.get(0);
        row.setOdaApplicable(false);
        row.setOdaCharge(new BigDecimal("99"));
        row.deactivate();

        assertThat(service.upsert(new SaveCommand(CP, PUNE, new BigDecimal("350"), null, null, 99L)))
                .isEqualTo(UpsertOutcome.UPDATED);

        assertThat(table).hasSize(1);
        assertThat(row.getRatePerBox()).isEqualByComparingTo("350");
        assertThat(row.isOdaApplicable()).isFalse();
        assertThat(row.getOdaCharge()).isEqualByComparingTo("99");
        assertThat(row.getStatus()).isEqualTo(DistrictFreightStatus.INACTIVE);
    }

    @Test
    void deletedRowDoesNotBlockNewOne() {
        View row = service.create(command(CP, PUNE, "300"));

        service.delete(row.id());

        assertThat(table).singleElement().satisfies(r -> assertThat(r.isDeleted()).isTrue());
        assertThat(service.list(CP)).isEmpty();
        assertThatThrownBy(() -> service.delete(row.id())).isInstanceOf(ResourceNotFoundException.class);
        service.create(command(CP, PUNE, "320"));
        assertThat(table).hasSize(2);
        verify(auditService).record(eq(AuditAction.CP_BOX_RATE_DELETED), eq("CpBoxRate"), any(), anyMap());
    }

    @Test
    void listSortsByDistrictName() {
        service.create(command(CP, PUNE, "300"));
        service.create(command(CP, GOA, "350"));
        service.create(command(OTHER_CP, PUNE, "400"));

        assertThat(service.list(CP)).extracting(View::districtName).containsExactly("North Goa", "Pune");
    }

    @Test
    void activateRefusesWhenAnotherLiveRowHasTheDistrict() {
        View row = service.create(command(CP, PUNE, "300"));
        assertThat(service.deactivate(row.id()).status()).isEqualTo("INACTIVE");
        assertThat(service.activate(row.id()).status()).isEqualTo("ACTIVE");
        service.deactivate(row.id());
        verify(auditService).record(eq(AuditAction.CP_BOX_RATE_ACTIVATED), eq("CpBoxRate"), any(), anyMap());
        // A stray second row, as if written behind the service's back.
        table.add(CpBoxRate.builder().branchId(CP).districtId(PUNE).ratePerBox(BigDecimal.ONE).build());

        assertThatThrownBy(() -> service.activate(row.id()))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessage("Pune already has a box rate for this CP.");
    }
}
