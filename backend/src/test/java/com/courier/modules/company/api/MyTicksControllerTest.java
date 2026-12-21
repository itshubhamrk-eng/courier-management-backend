package com.courier.modules.company.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.api.MyTicksController.MyTicksResponse;
import com.courier.modules.company.application.SwitchedMenus;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import com.courier.shared.security.TickLookupPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class MyTicksControllerTest {

    private EffectiveTicks stored;

    private final TickLookupPort lookup = new TickLookupPort() {
        @Override
        public EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles) {
            return stored;
        }

        @Override
        public void evictUser(UUID userId) {
        }

        @Override
        public void evictCompany(UUID companyId) {
        }
    };

    private boolean hasOwnBranch = true;

    private final MyTicksController controller =
            new MyTicksController(lookup, new SwitchedMenus(Set.of("booking", "shipment-search")),
                    (userId, companyId) -> hasOwnBranch);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nonAdminGetsOnlyTheirTickedSwitchedMenus() {
        signIn(Roles.OPERATOR);
        stored = new EffectiveTicks(false, false,
                Map.of("booking", Set.of(TickAction.READ), "manifest", Set.of(TickAction.READ)), Set.of());

        MyTicksResponse body = controller.mine().data();

        assertThat(body.admin()).isFalse();
        assertThat(body.switchedMenus()).containsExactly("booking", "shipment-search");
        assertThat(body.ticks()).isEqualTo(Map.of("booking", List.of("READ")));
    }

    @Test
    void actionsComeBackInAFixedOrder() {
        signIn(Roles.OPERATOR);
        stored = new EffectiveTicks(false, false,
                Map.of("booking", Set.of(TickAction.DOWNLOAD, TickAction.READ, TickAction.CREATE)), Set.of());

        assertThat(controller.mine().data().ticks().get("booking"))
                .containsExactly("CREATE", "READ", "DOWNLOAD");
    }

    @Test
    void companyAdminGetsEverySwitchedMenuExceptLockedOnes() {
        signIn(Roles.COMPANY_ADMIN);
        stored = new EffectiveTicks(false, true, Map.of(), Set.of("booking"));

        MyTicksResponse body = controller.mine().data();

        assertThat(body.admin()).isTrue();
        assertThat(body.ticks()).containsOnlyKeys("shipment-search");
        assertThat(body.ticks().get("shipment-search"))
                .containsExactly("CREATE", "READ", "UPDATE", "DELETE", "DOWNLOAD");
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@acme.test",
                Set.of(role), Set.of(), "token");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    @Test
    void allBranchesTrueWithoutBranch() {
        signIn(Roles.OPERATOR);
        stored = new EffectiveTicks(false, false, Map.of(), Set.of());
        hasOwnBranch = false;

        assertThat(controller.mine().data().allBranches()).isTrue();
    }

    @Test
    void allBranchesFalseForPlacedUser() {
        signIn(Roles.OPERATOR);
        stored = new EffectiveTicks(false, false, Map.of(), Set.of());
        hasOwnBranch = true;

        assertThat(controller.mine().data().allBranches()).isFalse();
    }
}
