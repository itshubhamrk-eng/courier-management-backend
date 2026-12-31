package com.courier.modules.master.application;

import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TbbChargeVisibilityTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();

    private final PaymentModeRepository repo = mock(PaymentModeRepository.class);
    private final TbbChargeVisibility visibility = new TbbChargeVisibility(repo);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    static void signIn(String... roles) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@acme.test",
                Set.of(roles), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @ParameterizedTest
    @ValueSource(strings = {Roles.BRANCH_MANAGER, Roles.HUB_MANAGER, Roles.OPERATOR, Roles.DRIVER,
            Roles.VIEWER, Roles.CUSTOMER, "ACCOUNTS", "FINANCE_USER"})
    @DisplayName("every role but Company Admin has TBB money hidden, and only TBB money")
    void nonAdminHidesTbbOnly(String role) {
        signIn(role);
        when(repo.findTbbModeIds(COMPANY)).thenReturn(List.of(TBB));

        assertThat(visibility.hides(TBB)).isTrue();
        assertThat(visibility.hides(PAID)).isFalse();
        assertThat(visibility.hiddenModes().test(null)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {Roles.COMPANY_ADMIN, Roles.SUPER_ADMIN, Roles.PLATFORM_ADMIN})
    @DisplayName("Company Admin and the platform tier see TBB money, without even a lookup")
    void adminSeesEverything(String role) {
        signIn(role);

        assertThat(visibility.hides(TBB)).isFalse();
        verify(repo, never()).findTbbModeIds(any());
    }

    @Test
    @DisplayName("an admin who also holds another role still sees TBB money")
    void adminWithExtraRole() {
        signIn(Roles.COMPANY_ADMIN, Roles.BRANCH_MANAGER);

        assertThat(visibility.callerSeesTbbCharges()).isTrue();
    }

    @Test
    @DisplayName("a system thread with no signed-in user sees everything")
    void systemThread() {
        assertThat(visibility.hides(TBB)).isFalse();
    }
}
