package com.courier.modules.ewaybill.application;

import com.courier.modules.ewaybill.application.CompanyEwayBillConfigService.Command;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider;
import com.courier.modules.ewaybill.application.provider.EwayBillProvider.ConnectionResult;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderFactory;
import com.courier.modules.ewaybill.application.provider.EwayBillProviderResolver;
import com.courier.modules.ewaybill.application.provider.EwayBillSandboxPolicy;
import com.courier.modules.ewaybill.application.provider.UnconfiguredEwayBillProvider;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillApiMode;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompanyEwayBillConfigServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String GSTIN = "27AAPFU0939F1ZV";

    private final CompanyEwayBillConfigRepository repository = mock(CompanyEwayBillConfigRepository.class);
    private final EwayBillRepository bills = mock(EwayBillRepository.class);
    private final EwayBillProvider provider = mock(EwayBillProvider.class);
    private final EwayBillProviderFactory factory = mock(EwayBillProviderFactory.class);

    @BeforeEach
    void bind() {
        CompanyContext.setCompanyId(COMPANY);
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(factory.gspProvider()).thenReturn("GENERIC");
        when(factory.create(any())).thenReturn(provider);
    }

    @AfterEach
    void unbind() {
        CompanyContext.clear();
    }

    private CompanyEwayBillConfigServiceImpl service(boolean allowSandbox) {
        EwayBillSandboxPolicy policy = new EwayBillSandboxPolicy(allowSandbox);
        return new CompanyEwayBillConfigServiceImpl(repository, mock(AuditService.class), bills,
                new EwayBillProviderResolver(repository, new UnconfiguredEwayBillProvider(), List.of(factory), policy),
                policy, mock(PlatformTransactionManager.class));
    }

    private static Command command(boolean enabled, EwayBillApiMode mode) {
        return new Command(GSTIN, enabled, mode, "GENERIC", null, "user1", "pa55word", "client", "s3cret", null);
    }

    private CompanyEwayBillConfig account(EwayBillApiMode mode) {
        CompanyEwayBillConfig c = new CompanyEwayBillConfig();
        c.setCompanyId(COMPANY);
        c.setVersion(0L);
        c.setGstin(GSTIN);
        c.setMode(mode);
        c.setGspProvider("GENERIC");
        c.setApiUsername("user1");
        c.setApiPassword("pa55word");
        c.setClientSecret("s3cret");
        when(repository.findByIdWithinCompany(c.getId(), COMPANY)).thenReturn(Optional.of(c));
        return c;
    }

    @Test
    void sandboxCannotBeEnabledByDefault() {
        assertThatThrownBy(() -> service(false).create(command(true, EwayBillApiMode.SANDBOX)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("test");
        verify(repository, never()).save(any());

        assertThat(service(false).create(command(false, EwayBillApiMode.SANDBOX)).isEnabled()).isFalse();
        assertThat(service(false).create(command(true, EwayBillApiMode.PRODUCTION)).isEnabled()).isTrue();
        assertThat(service(true).create(command(true, EwayBillApiMode.SANDBOX)).isEnabled()).isTrue();
    }

    @Test
    void connectionTestHidesSecrets() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.PRODUCTION);
        when(provider.testConnection()).thenReturn(new ConnectionResult(true, false,
                "Login failed for user1 with pa55word / s3cret"));

        ConnectionResult result = service(false).testConnection(c.getId());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).contains("Login failed").doesNotContain("pa55word").doesNotContain("s3cret");
    }

    @Test
    void connectionTestThatThrowsIsAnswered() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.PRODUCTION);
        when(provider.testConnection()).thenThrow(new IllegalStateException("url?password=pa55word"));

        ConnectionResult result = service(false).testConnection(c.getId());

        assertThat(result.ok()).isFalse();
        assertThat(result.message()).doesNotContain("pa55word");
    }

    @Test
    void connectionTestOnBlockedAccount() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.PRODUCTION);
        c.setEnabled(true);
        c.setBlockedAt(Instant.now());
        c.setBlockedReason("Invalid password");
        when(provider.testConnection()).thenReturn(new ConnectionResult(true, false, "Invalid password"));
        service(false).testConnection(c.getId());
        assertThat(c.isBlocked()).as("a failed test leaves it blocked").isTrue();

        when(provider.testConnection()).thenReturn(new ConnectionResult(true, true, "Login accepted."));
        assertThat(service(false).testConnection(c.getId()).ok()).isTrue();

        assertThat(c.isBlocked()).isFalse();
        verify(bills).resumeAfterAccountFix(eq(COMPANY), any());
    }

    @Test
    void connectionTestOfASandboxAccountWhereSandboxIsOff() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.SANDBOX);

        ConnectionResult result = service(false).testConnection(c.getId());

        assertThat(result.ok()).isFalse();
        verify(provider, never()).testConnection();
    }

    @Test
    void connectionTestSaysWhatIsMissing() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.PRODUCTION);
        when(factory.create(any())).thenThrow(new IllegalStateException("No production address is set up."));

        assertThat(service(false).testConnection(c.getId()).message()).isEqualTo("No production address is set up.");
    }

    @Test
    void switchingAnAccountOnLetsTheHeldBillsGo() {
        CompanyEwayBillConfig c = account(EwayBillApiMode.PRODUCTION);
        c.setEnabled(false);
        service(false).update(c.getId(), command(false, EwayBillApiMode.PRODUCTION));
        verify(bills, never()).resumeAfterAccountFix(any(), any());

        service(false).update(c.getId(), command(true, EwayBillApiMode.PRODUCTION));
        verify(bills).resumeAfterAccountFix(eq(COMPANY), any());

        service(false).update(c.getId(), command(true, EwayBillApiMode.PRODUCTION));
        verify(bills, org.mockito.Mockito.times(1)).resumeAfterAccountFix(any(), any());
        service(false).create(command(true, EwayBillApiMode.PRODUCTION));
        verify(bills, org.mockito.Mockito.times(2)).resumeAfterAccountFix(any(), any());
    }
}
