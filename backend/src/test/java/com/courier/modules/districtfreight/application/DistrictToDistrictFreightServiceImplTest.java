package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreightRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.DuplicateResourceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DistrictToDistrictFreightServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID PUNE = UUID.randomUUID();
    private static final UUID SATARA = UUID.randomUUID();
    private static final UUID MH = UUID.randomUUID();

    @Mock private DistrictToDistrictFreightRepository repository;
    @Mock private DistrictLookupPort districtLookup;
    @Mock private AuditService auditService;

    private DistrictToDistrictFreightServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DistrictToDistrictFreightServiceImpl(repository, districtLookup, auditService);
        CompanyContext.setCompanyId(COMPANY);
        when(districtLookup.findDistrict(PUNE))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(PUNE, "PUNE", "Pune", true)));
        when(districtLookup.findDistrict(SATARA))
                .thenReturn(Optional.of(new DistrictLookupPort.DistrictRef(SATARA, "SATARA", "Satara", true)));
        when(districtLookup.findState(MH))
                .thenReturn(Optional.of(new DistrictLookupPort.StateRef(MH, "MH", "Maharashtra", true)));
        when(repository.save(any(DistrictToDistrictFreight.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    private SaveDistrictToDistrictFreightRequest request(UUID toDistrictId, UUID toStateId,
                                                         DistrictFreightStatus status) {
        return request(toDistrictId, toStateId, status, 3L);
    }

    private SaveDistrictToDistrictFreightRequest request(UUID toDistrictId, UUID toStateId,
                                                         DistrictFreightStatus status, Long version) {
        BigDecimal ten = new BigDecimal("10");
        return new SaveDistrictToDistrictFreightRequest(PUNE, toDistrictId, toStateId,
                ten, ten, ten, ten, ten, ten, null, null, status, version);
    }

    @Test
    void createSavesActiveRowWithDefaultOda() {
        DistrictToDistrictFreight saved = service.create(request(SATARA, null, null));

        assertThat(saved.getFromDistrictId()).isEqualTo(PUNE);
        assertThat(saved.getToDistrictId()).isEqualTo(SATARA);
        assertThat(saved.getToStateId()).isNull();
        assertThat(saved.getStatus()).isEqualTo(DistrictFreightStatus.ACTIVE);
        assertThat(saved.isOdaApplicable()).isTrue();
        assertThat(saved.getOdaCharge()).isEqualByComparingTo("250");
    }

    @Test
    void createRefusesBothDistrictAndState() {
        assertThatThrownBy(() -> service.create(request(SATARA, MH, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not both");
        verify(repository, never()).save(any());
    }

    @Test
    void createRefusesNeither() {
        assertThatThrownBy(() -> service.create(request(null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not neither");
        verify(repository, never()).save(any());
    }

    @Test
    void createRefusesDuplicatePair() {
        when(repository.isDistrictPairTaken(COMPANY, PUNE, SATARA, null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(request(SATARA, null, null)))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Pune")
                .hasMessageContaining("Satara");
        verify(repository, never()).save(any());
    }

    @Test
    void createRefusesDuplicateStatePair() {
        when(repository.isStatePairTaken(COMPANY, PUNE, MH, null)).thenReturn(true);

        assertThatThrownBy(() -> service.create(request(null, MH, null)))
                .isInstanceOf(DuplicateResourceException.class)
                .hasMessageContaining("Maharashtra");
        verify(repository, never()).save(any());
    }

    private DistrictToDistrictFreight existing() {
        DistrictToDistrictFreight row = new DistrictToDistrictFreight();
        row.setId(UUID.randomUUID());
        row.setVersion(3L);
        row.setCompanyId(COMPANY);
        row.setFromDistrictId(PUNE);
        row.setToStateId(MH);
        row.setStatus(DistrictFreightStatus.INACTIVE);
        when(repository.findByIdWithinCompany(row.getId(), COMPANY)).thenReturn(Optional.of(row));
        return row;
    }

    @Test
    void updateKeepsPairUniqueness() {
        DistrictToDistrictFreight row = existing();
        when(repository.isDistrictPairTaken(COMPANY, PUNE, SATARA, row.getId())).thenReturn(true);

        assertThatThrownBy(() -> service.update(row.getId(), request(SATARA, null, null)))
                .isInstanceOf(DuplicateResourceException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateKeepsStatusWhenOmitted() {
        DistrictToDistrictFreight row = existing();

        DistrictToDistrictFreight saved = service.update(row.getId(), request(null, MH, null));

        assertThat(saved.getStatus()).isEqualTo(DistrictFreightStatus.INACTIVE);
        verify(repository).isStatePairTaken(COMPANY, PUNE, MH, row.getId());
    }

    @Test
    void updateRejectsStaleVersion() {
        DistrictToDistrictFreight row = existing();

        assertThatThrownBy(() -> service.update(row.getId(), request(SATARA, null, null, 2L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void updateRequiresVersion() {
        DistrictToDistrictFreight row = existing();

        assertThatThrownBy(() -> service.update(row.getId(), request(SATARA, null, null, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("version");
        verify(repository, never()).save(any());
    }

    @Test
    void deleteSoftDeletes() {
        DistrictToDistrictFreight row = existing();

        service.delete(row.getId());

        assertThat(row.isDeleted()).isTrue();
        verify(repository).save(row);
        verify(repository, never()).delete(any(DistrictToDistrictFreight.class));
    }
}
