package com.courier.modules.ewaybill.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.ewaybill.application.EwayBillMonitorService.Counts;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfig;
import com.courier.modules.ewaybill.domain.CompanyEwayBillConfigRepository;
import com.courier.modules.ewaybill.domain.EwayBillMonitorView;
import com.courier.modules.ewaybill.domain.EwayBillRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EwayBillMonitorServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID OWN = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();

    private final EwayBillRepository repository = mock(EwayBillRepository.class);
    private final CompanyEwayBillConfigRepository configs = mock(CompanyEwayBillConfigRepository.class);
    private final UserService users = mock(UserService.class);
    private final EwayBillMonitorService service = new EwayBillMonitorService(repository, configs, users);

    @BeforeEach
    void bind() {
        CompanyContext.setCompanyId(COMPANY);
        when(repository.monitor(any(), any(), any(), any(), any(), any())).thenReturn(Page.empty());
    }

    @AfterEach
    void unbind() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@test.com", Set.of(role),
                "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    @Test
    void branchUserSeesOnlyOwnBranch() {
        signIn(Roles.BRANCH_MANAGER);
        User user = mock(User.class);
        when(user.getBranchId()).thenReturn(OWN);
        when(users.getCurrent()).thenReturn(user);

        service.search("ALL", OTHER, 0, 20);
        service.counts(OTHER);

        verify(repository).monitor(eq(COMPANY), eq("ALL"), eq(OWN), any(), any(), any());
        verify(repository).monitorCount(eq(COMPANY), eq("ALL"), eq(OWN), any(), any());
    }

    @Test
    void adminMayFilterAnyBranch() {
        signIn(Roles.COMPANY_ADMIN);

        service.search("expiring", OTHER, 0, 20);
        service.search(null, null, 0, 20);

        verify(repository).monitor(eq(COMPANY), eq("EXPIRING"), eq(OTHER), any(), any(), any());
        verify(repository).monitor(eq(COMPANY), eq("ALL"), eq(null), any(), any(), any());
    }

    @Test
    void unknownViewRefused() {
        signIn(Roles.COMPANY_ADMIN);
        assertThatThrownBy(() -> service.search("LATE", null, 0, 20)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void countsSayWhyTheAccountIsBlocked() {
        signIn(Roles.COMPANY_ADMIN);
        CompanyEwayBillConfig off = new CompanyEwayBillConfig();
        off.setBlockedAt(Instant.now());
        off.setBlockedReason("old");
        CompanyEwayBillConfig blocked = new CompanyEwayBillConfig();
        blocked.setEnabled(true);
        blocked.setBlockedAt(Instant.now());
        blocked.setBlockedReason("Invalid password");
        when(configs.findAllWithinCompany(COMPANY)).thenReturn(List.of(off, blocked));
        when(repository.monitorCount(any(), eq("EXPIRING"), any(), any(), any()))
                .thenReturn(3L);

        Counts counts = service.counts(null);

        assertThat(counts.accountBlockedReason()).isEqualTo("Invalid password");
        assertThat(counts.counts()).containsEntry(EwayBillMonitorView.EXPIRING, 3L)
                .containsKeys(EwayBillMonitorView.values());
    }
}
