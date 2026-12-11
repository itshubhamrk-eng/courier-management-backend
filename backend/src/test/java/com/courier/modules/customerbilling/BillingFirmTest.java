package com.courier.modules.customerbilling;

import com.courier.modules.customerbilling.application.BillingFirmService;
import com.courier.modules.customerbilling.application.CustomerInvoiceGenerator;
import com.courier.modules.customerbilling.domain.BillingFirm;
import com.courier.modules.customerbilling.domain.BillingFirmRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillingFirmTest {

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
    }

    @Test
    @DisplayName("a firm normalises GSTIN and prefix to upper case and trims blanks to null")
    void normalises() {
        BillingFirm f = new BillingFirm("  Second Firm LLP ", "27abcde1234f1z5", "  ", " 9876543210 ", null, " sf ");
        assertThat(f.getFirmName()).isEqualTo("Second Firm LLP");
        assertThat(f.getGstNumber()).isEqualTo("27ABCDE1234F1Z5");
        assertThat(f.getAddress()).isNull();
        assertThat(f.getInvoicePrefix()).isEqualTo("SF");
        assertThat(f.isActive()).isTrue();
        assertThat(f.contactLine()).isEqualTo("9876543210");
    }

    @Test
    @DisplayName("name, GSTIN and prefix are validated; BI is reserved for the company profile")
    void validates() {
        assertThatThrownBy(() -> new BillingFirm(" ", null, null, null, null, "SF")).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> new BillingFirm("X", "27ABCDE1234", null, null, null, "SF")).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> new BillingFirm("X", null, null, null, null, "S")).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> new BillingFirm("X", null, null, null, null, "SF-1")).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> new BillingFirm("X", null, null, null, null, "bi"))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("BI");
        assertThatThrownBy(() -> new BillingFirm("X", null, null, null, "not-an-email", "SF")).isInstanceOf(BusinessRuleException.class);
        assertThat(new BillingFirm("X", null, null, null, null, "SF2026").getInvoicePrefix()).isEqualTo("SF2026");
    }

    @Test
    @DisplayName("each series numbers as <prefix>yymm-")
    void numberPrefix() {
        assertThat(CustomerInvoiceGenerator.numberPrefix(BillingFirm.DEFAULT_PREFIX, LocalDate.of(2026, 12, 11))).isEqualTo("BI2612-");
        assertThat(CustomerInvoiceGenerator.numberPrefix("SF", LocalDate.of(2027, 1, 3))).isEqualTo("SF2701-");
    }

    @Test
    @DisplayName("a prefix already used by another firm of the company is refused")
    void duplicatePrefix() {
        UUID company = UUID.randomUUID();
        CompanyContext.setCompanyId(company);
        BillingFirmRepository repo = mock(BillingFirmRepository.class);
        BillingFirmService service = new BillingFirmService(repo, mock(AuditService.class));
        when(repo.countPrefix(any(), eq("SF"), isNull())).thenReturn(1L);

        assertThatThrownBy(() -> service.create(new BillingFirmService.FirmInput("Second", null, null, null, null, "sf", null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("SF");
        verify(repo, never()).save(any());
    }

    @Test
    @DisplayName("a new firm can be saved inactive")
    void createInactive() {
        CompanyContext.setCompanyId(UUID.randomUUID());
        BillingFirmRepository repo = mock(BillingFirmRepository.class);
        when(repo.save(any())).thenAnswer(a -> a.getArgument(0));
        BillingFirmService service = new BillingFirmService(repo, mock(AuditService.class));

        BillingFirm f = service.create(new BillingFirmService.FirmInput("Second", null, null, null, null, "SF", false));
        assertThat(f.isActive()).isFalse();
    }
}
