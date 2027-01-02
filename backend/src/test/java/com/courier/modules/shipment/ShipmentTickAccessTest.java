package com.courier.modules.shipment;

import com.courier.modules.company.application.SwitchedMenus;
import com.courier.modules.shipment.application.ShipmentServiceImpl;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import com.courier.shared.security.TickLookupPort;
import com.courier.shared.security.Ticks;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Evaluates the real {@code @PreAuthorize} text on {@link ShipmentServiceImpl}'s methods the
 * way Spring Security does, with the {@code @ticks} bean backed by a stub of the stored ticks.
 */
class ShipmentTickAccessTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();

    private EffectiveTicks stored = new EffectiveTicks(false, false, Map.of(), Set.of());

    private final Ticks ticks = new Ticks(new TickLookupPort() {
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
    });

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role, String... permissions) {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "someone@acme.test",
                Set.of(role), Set.of(permissions), "token");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
    }

    private void holds(String menu, TickAction... actions) {
        stored = new EffectiveTicks(false, false, Map.of(menu, Set.of(actions)), Set.of());
    }

    /** Does the signed-in user pass the access check written on this service method? */
    private boolean allowed(String methodName) {
        List<Method> methods = Arrays.stream(ShipmentServiceImpl.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName) && m.isAnnotationPresent(PreAuthorize.class))
                .toList();
        assertThat(methods).as("methods named " + methodName + " with an access check").isNotEmpty();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        boolean result = true;
        for (Method method : methods) {
            EvaluationContext context = handler.createEvaluationContext(authentication, invocationOf(method));
            ((StandardEvaluationContext) context).setBeanResolver((ctx, name) -> {
                assertThat(name).isEqualTo("ticks");
                return ticks;
            });
            Boolean value = new SpelExpressionParser()
                    .parseExpression(method.getAnnotation(PreAuthorize.class).value())
                    .getValue(context, Boolean.class);
            result &= Boolean.TRUE.equals(value);
        }
        return result;
    }

    private static MethodInvocation invocationOf(Method method) {
        return new MethodInvocation() {
            @Override
            public Method getMethod() {
                return method;
            }

            @Override
            public Object[] getArguments() {
                return new Object[method.getParameterCount()];
            }

            @Override
            public Object proceed() {
                return null;
            }

            @Override
            public Object getThis() {
                return method;   // any object: the expressions under test never use the target
            }

            @Override
            public AccessibleObject getStaticPart() {
                return method;
            }
        };
    }

    @Test
    @DisplayName("an operator who holds the old permission but no Create tick cannot book")
    void operatorWithoutCreateTickCannotBook() {
        signIn(Roles.OPERATOR, "SHIPMENT_CREATE");

        assertThat(allowed("create")).isFalse();
        assertThat(allowed("preview")).isFalse();
    }

    @Test
    @DisplayName("a custom role with a Create tick on any booking menu can book")
    void customRoleWithCreateTickCanBook() {
        signIn("FRONT_DESK");
        holds("quick-booking", TickAction.CREATE);

        assertThat(allowed("create")).isTrue();
        assertThat(allowed("preview")).isTrue();
    }

    @Test
    @DisplayName("edit needs the Update tick on Shipment Search; the old role tier no longer decides")
    void updateTickNeededToEdit() {
        signIn(Roles.BRANCH_MANAGER, "SHIPMENT_UPDATE");
        assertThat(allowed("update")).isFalse();
        assertThat(allowed("addDocument")).isFalse();

        holds("shipment-search", TickAction.READ, TickAction.UPDATE);
        assertThat(allowed("update")).isTrue();
        assertThat(allowed("addDocument")).isTrue();
    }

    @Test
    @DisplayName("a hub manager may edit with no Update tick (owner, 2027-01-02), but not cancel")
    void hubManagerEditsWithoutTick() {
        signIn(Roles.HUB_MANAGER);

        assertThat(allowed("update")).isTrue();
        assertThat(allowed("addDocument")).isTrue();
        assertThat(allowed("cancel")).isFalse();
    }

    @Test
    @DisplayName("a hub manager is still refused when the company has locked Shipment Search")
    void hubManagerRefusedOnLockedMenu() {
        signIn(Roles.HUB_MANAGER);
        stored = new EffectiveTicks(false, false, Map.of(), Set.of("shipment-search"));

        assertThat(allowed("update")).isFalse();
    }

    @Test
    @DisplayName("other roles without the Update tick still cannot edit")
    void otherRolesStillNeedTick() {
        signIn(Roles.OPERATOR, "SHIPMENT_UPDATE");

        assertThat(allowed("update")).isFalse();
    }

    @Test
    @DisplayName("cancel needs the Delete tick; Update alone is not enough")
    void deleteTickNeededToCancel() {
        signIn(Roles.OPERATOR, "SHIPMENT_DELETE");
        holds("shipment-search", TickAction.READ, TickAction.UPDATE);
        assertThat(allowed("cancel")).isFalse();

        holds("shipment-search", TickAction.DELETE);
        assertThat(allowed("cancel")).isTrue();
    }

    @Test
    @DisplayName("a company admin is allowed with no rows stored")
    void companyAdminAllowedWithNoRows() {
        signIn(Roles.COMPANY_ADMIN);
        stored = new EffectiveTicks(false, true, Map.of(), Set.of());

        assertThat(allowed("create")).isTrue();
        assertThat(allowed("update")).isTrue();
        assertThat(allowed("cancel")).isTrue();
    }

    @Test
    @DisplayName("a menu the company has locked is refused even to its admin")
    void lockedMenuRefusedEvenToAdmin() {
        signIn(Roles.COMPANY_ADMIN);
        stored = new EffectiveTicks(false, true, Map.of(), Set.of("shipment-search"));

        assertThat(allowed("cancel")).isFalse();
    }

    @Test
    @DisplayName("reads and prints stay open to any signed-in user")
    void readsUnchanged() {
        signIn("FRONT_DESK");

        assertThat(allowed("getById")).isTrue();
        assertThat(allowed("timeline")).isTrue();
    }

    @Test
    @DisplayName("movement and admin-only methods keep their old rules")
    void movementAndAdminOnlyMethodsUnchanged() {
        signIn(Roles.HUB_MANAGER, "HUB_IN_SCAN");
        assertThat(allowed("inScan")).isTrue();
        assertThat(allowed("changePaymentMode")).isFalse();

        signIn(Roles.COMPANY_ADMIN);
        assertThat(allowed("changePaymentMode")).isTrue();
    }

    @Test
    @DisplayName("the six shipment menus are decided by ticks")
    void shipmentMenusAreSwitched() {
        assertThat(new SwitchedMenus().all()).contains("booking", "quick-booking", "business-booking",
                "consignment-booking", "shipment-search", "track");
    }
}
