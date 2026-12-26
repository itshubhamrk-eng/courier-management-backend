package com.courier.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class TicksTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();

    private EffectiveTicks stored =
            new EffectiveTicks(false, false, Map.of("booking", Set.of(TickAction.READ)), Set.of());

    private final TickLookupPort lookup = new TickLookupPort() {
        @Override
        public EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles) {
            assertThat(userId).isEqualTo(USER);
            assertThat(companyId).isEqualTo(COMPANY);
            return stored;
        }

        @Override
        public void evictUser(UUID userId) {
        }

        @Override
        public void evictCompany(UUID companyId) {
        }
    };

    private final Ticks ticks = new Ticks(lookup);

    @BeforeEach
    void signIn() {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "clerk@acme.test",
                Set.of(Roles.OPERATOR), Set.of(), "token");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void canFollowsTheUsersTicks() {
        assertThat(ticks.can("booking", "READ")).isTrue();
        assertThat(ticks.can("booking", "CREATE")).isFalse();
        assertThat(ticks.can("shipment-search", "READ")).isFalse();
    }

    @Test
    void canAnyTrueWhenOneMatches() {
        assertThat(ticks.canAny("shipment-search:READ", "booking:READ")).isTrue();
        assertThat(ticks.canAny("shipment-search:READ", "booking:CREATE")).isFalse();
    }

    @Test
    void badActionThrows() {
        assertThatThrownBy(() -> ticks.can("booking", "APPROVE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ticks.canAny("booking"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nobodySignedInIsDenied() {
        SecurityContextHolder.clearContext();

        assertThat(ticks.can("booking", "READ")).isFalse();
    }

    private void signInFromApp() {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "clerk@acme.test",
                Set.of(Roles.VIEWER), Set.of(MobileOperations.AUTHORITY), "token");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @Test
    void appLoginPassesAnOperationWithoutATick() {
        assertThat(ticks.canAnyOrInApp("booking:CREATE")).isFalse();
        signInFromApp();
        assertThat(ticks.canAnyOrInApp("booking:CREATE")).isTrue();
        // Checks that did not opt in still follow the ticks.
        assertThat(ticks.canAny("booking:CREATE")).isFalse();
    }

    @Test
    void appLoginIsStillStoppedByACompanyLock() {
        stored = new EffectiveTicks(false, false, Map.of(), Set.of("booking"));
        signInFromApp();
        assertThat(ticks.canAnyOrInApp("booking:CREATE")).isFalse();
        assertThat(ticks.canAnyOrInApp("booking:CREATE", "quick-booking:CREATE")).isTrue();
    }
}
