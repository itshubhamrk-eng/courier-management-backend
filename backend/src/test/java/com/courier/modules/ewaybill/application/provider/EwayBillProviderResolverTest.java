package com.courier.modules.ewaybill.application.provider;

import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillApiMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EwayBillProviderResolverTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String A = "27AAPFU0939F1ZV";
    private static final String B = "29AAGCB7383J1Z4";

    private final CompanyEwayBillConfigRepository repository = mock(CompanyEwayBillConfigRepository.class);
    private final EwayBillProvider deployment = mock(EwayBillProvider.class);
    private final List<GspAccount> built = new ArrayList<>();
    private EwayBillProviderResolver resolver;

    @BeforeEach
    void setUp() {
        EwayBillProviderFactory generic = new EwayBillProviderFactory() {
            @Override public String gspProvider() { return "GENERIC"; }
            @Override public EwayBillProvider create(GspAccount account) {
                if ("BROKEN".equals(account.username())) throw new IllegalStateException("No sandbox address is set up.");
                built.add(account);
                return mock(EwayBillProvider.class);
            }
        };
        resolver = new EwayBillProviderResolver(repository, deployment, List.of(generic), new EwayBillSandboxPolicy(true));
    }

    private static CompanyEwayBillConfig config(String gstin, boolean enabled, String gsp) {
        CompanyEwayBillConfig c = new CompanyEwayBillConfig();
        c.setId(UUID.randomUUID());
        c.setCompanyId(COMPANY);
        c.setVersion(0L);
        c.setGstin(gstin);
        c.setEnabled(enabled);
        c.setMode(EwayBillApiMode.SANDBOX);
        c.setGspProvider(gsp);
        c.setApiUsername("user");
        c.setApiPassword("pw");
        c.setTransporterId(gstin);
        return c;
    }

    @Test
    @DisplayName("no enabled account: the deployment's own provider")
    void noAccountUsesDeployment() {
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, false, "GENERIC")));

        EwayBillProviderResolver.Resolved r = resolver.resolve(COMPANY, A, B);

        assertThat(r.provider()).isSameAs(deployment);
        assertThat(r.account()).isNull();
    }

    @Test
    @DisplayName("the consignor's GSTIN wins, then the consignee's")
    void matchesParties() {
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(B, true, null), config(A, true, null)));

        assertThat(resolver.resolve(COMPANY, " 27aapfu0939f1zv ", B).gstin()).isEqualTo(A);
        assertThat(resolver.resolve(COMPANY, null, B).gstin()).isEqualTo(B);
        assertThat(resolver.resolve(COMPANY, A, B).transporterId()).isEqualTo(A);
    }

    @Test
    @DisplayName("one enabled account serves any bill; several with no match refuse instead of guessing")
    void singleOrAmbiguous() {
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, true, "generic")));
        assertThat(resolver.resolve(COMPANY, null, null).gstin()).isEqualTo(A);

        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, true, null), config(B, true, null)));
        EwayBillProviderResolver.Resolved r = resolver.resolve(COMPANY, null, null);
        assertThat(r.account()).isNull();
        assertThat(r.provider().generatePartA(null).failureReason()).contains("none is for the consignor");
    }

    @Test
    @DisplayName("an account for an unknown GSP, or one the deployment cannot serve, refuses with the reason")
    void unknownOrBrokenGsp() {
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, true, "ACME")));
        assertThat(resolver.resolve(COMPANY, A, null).provider().generatePartA(null).failureReason())
                .contains("No adapter for GSP \"ACME\"").contains("GENERIC");

        CompanyEwayBillConfig broken = config(A, true, null);
        broken.setApiUsername("BROKEN");
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(broken));
        assertThat(resolver.resolve(COMPANY, A, null).provider().generatePartA(null).failureReason())
                .isEqualTo("No sandbox address is set up.");
    }

    @Test
    @DisplayName("no provider only when neither the deployment nor an enabled account has one")
    void hasNoProvider() {
        EwayBillProviderResolver bare = new EwayBillProviderResolver(repository, new UnconfiguredEwayBillProvider(),
                List.of(), new EwayBillSandboxPolicy(true));
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, false, null)));
        assertThat(bare.hasNoProvider(COMPANY)).isTrue();
        assertThat(resolver.hasNoProvider(COMPANY)).isFalse();

        // Enabled but unusable still counts: its refusal must be seen and fixed.
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, true, "ACME")));
        assertThat(bare.hasNoProvider(COMPANY)).isFalse();
    }

    @Test
    @DisplayName("an enabled account counts even while it is blocked; the deployment's provider does not")
    void enabledAccountEvenWhenBlocked() {
        CompanyEwayBillConfig blocked = config(A, true, "GENERIC");
        blocked.setBlockedAt(java.time.Instant.now());
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(blocked))
                .thenReturn(List.of(config(A, false, "GENERIC")));

        assertThat(resolver.hasEnabledAccount(COMPANY)).isTrue();
        assertThat(resolver.hasEnabledAccount(COMPANY)).isFalse();
    }

    @Test
    @DisplayName("a built provider is reused until the account is saved again")
    void cachedPerVersion() {
        CompanyEwayBillConfig c = config(A, true, null);
        when(repository.findAllWithinCompany(any())).thenReturn(List.of(c));

        EwayBillProvider first = resolver.resolve(COMPANY, A, null).provider();
        assertThat(resolver.resolve(COMPANY, A, null).provider()).isSameAs(first);
        c.setVersion(1L);
        assertThat(resolver.resolve(COMPANY, A, null).provider()).isNotSameAs(first);
        assertThat(built).hasSize(2);
    }

    @Test
    @DisplayName("the account never prints its secrets")
    void accountToStringHidesSecrets() {
        GspAccount account = new GspAccount(UUID.randomUUID(), 0L, COMPANY, A, false, "GENERIC", null, "user",
                "hunter2", "cid", "s3cret");
        assertThat(account.toString()).doesNotContain("hunter2").doesNotContain("s3cret").contains(A);
    }

    @Test
    void resolverRefusesSandboxWhenSwitchOff() {
        EwayBillProviderFactory factory = mock(EwayBillProviderFactory.class);
        when(factory.gspProvider()).thenReturn("GENERIC");
        EwayBillProviderResolver strict = new EwayBillProviderResolver(repository, deployment, List.of(factory),
                new EwayBillSandboxPolicy(false));
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(config(A, true, "GENERIC")));

        EwayBillProvider.PartBResult result = strict.resolve(COMPANY, A, B).provider().updatePartB(null);

        assertThat(result.success()).isFalse();
        assertThat(result.failureReason()).contains("test account");
        org.mockito.Mockito.verify(factory, org.mockito.Mockito.never()).create(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("a refusal of a login that was changed meanwhile does not block the new one")
    void lateRefusalDoesNotBlockASavedAccount() {
        CompanyEwayBillConfig c = config(A, true, "GENERIC");
        c.setVersion(3L);
        when(repository.findAllWithinCompany(COMPANY)).thenReturn(List.of(c));
        when(repository.findByIdWithinCompany(any(), any())).thenReturn(java.util.Optional.of(c));
        GspAccount used = resolver.resolve(COMPANY, A, null).account();
        c.setVersion(4L);

        assertThat(resolver.block(used, "wrong password")).isFalse();
        assertThat(c.isBlocked()).isFalse();

        assertThat(resolver.block(resolver.resolve(COMPANY, A, null).account(), "wrong password")).isTrue();
        assertThat(c.isBlocked()).isTrue();
    }
}
