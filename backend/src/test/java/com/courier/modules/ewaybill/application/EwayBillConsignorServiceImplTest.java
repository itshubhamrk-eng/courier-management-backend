package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.EwayBillConsignorService.Command;
import com.courier.modules.ewaybill.domain.EwayBillConsignor;
import com.courier.modules.ewaybill.domain.EwayBillConsignorRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EwayBillConsignorServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String GSTIN = "27AAPFU0939F1ZV";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);

    private final EwayBillConsignorRepository repository = mock(EwayBillConsignorRepository.class);
    private final EwayBillConsignorServiceImpl service = new EwayBillConsignorServiceImpl(repository,
            mock(AuditService.class));

    @BeforeEach
    void bind() {
        CompanyContext.setCompanyId(COMPANY);
        when(repository.save(any())).thenAnswer(inv -> {
            EwayBillConsignor c = inv.getArgument(0);
            if (c.getId() == null) c.setId(UUID.randomUUID());
            return c;
        });
    }

    @AfterEach
    void unbind() {
        CompanyContext.clear();
    }

    private EwayBillConsignor existing() {
        EwayBillConsignor c = new EwayBillConsignor();
        c.setId(UUID.randomUUID());
        c.setGstin(GSTIN);
        c.setName("Sender");
        c.setAuthorised(true);
        c.setAuthorisedOn(DAY);
        when(repository.findByGstinWithinCompany(GSTIN, COMPANY)).thenReturn(Optional.of(c));
        when(repository.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        return c;
    }

    @Test
    void savesAnAuthorisedCustomer() {
        EwayBillConsignor c = service.create(new Command(" 27aapfu0939f1zv ", " Sender ", true, DAY, "Letter 12", false));

        assertThat(c.getGstin()).isEqualTo(GSTIN);
        assertThat(c.getName()).isEqualTo("Sender");
        assertThat(c.isAuthorised()).isTrue();
    }

    @Test
    void duplicateGstinRefused() {
        existing();
        assertThatThrownBy(() -> service.create(new Command(GSTIN, "Again", false, null, null, false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already");
    }

    @Test
    void invalidGstinRefused() {
        assertThatThrownBy(() -> service.create(new Command("27AAPFU0939F1ZZ", "X", false, null, null, false)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void authorisedNeedsADate() {
        assertThatThrownBy(() -> service.create(new Command(GSTIN, "X", true, null, null, false)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("date");
    }

    @Test
    void markEInvoiceKeepsAuthorisation() {
        EwayBillConsignor c = existing();

        service.markEInvoice(COMPANY, GSTIN, "Sender");

        assertThat(c.isEInvoiceEnabled()).isTrue();
        assertThat(c.isAuthorised()).isTrue();
    }

    @Test
    void markEInvoiceAddsAMissingCustomer() {
        service.markEInvoice(COMPANY, GSTIN, null);

        ArgumentCaptor<EwayBillConsignor> saved = ArgumentCaptor.forClass(EwayBillConsignor.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo(GSTIN);
        assertThat(saved.getValue().isEInvoiceEnabled()).isTrue();
        assertThat(saved.getValue().isAuthorised()).isFalse();
    }

    @Test
    void markEInvoiceIgnoresUnregisteredSenders() {
        service.markEInvoice(COMPANY, null, "Walk-in");
        service.markEInvoice(COMPANY, "URP", "Walk-in");
        verify(repository, never()).save(any());
    }
}
