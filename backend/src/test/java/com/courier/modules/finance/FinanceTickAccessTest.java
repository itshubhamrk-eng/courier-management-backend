package com.courier.modules.finance;

import static com.courier.shared.security.TickAction.CREATE;
import static com.courier.shared.security.TickAction.READ;
import static com.courier.shared.security.TickAction.UPDATE;
import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.finance.api.BranchWalletController;
import com.courier.modules.finance.application.WalletServiceImpl;
import com.courier.modules.finance.application.WalletTopupRequestServiceImpl;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import com.courier.shared.security.TickLookupPort;
import com.courier.shared.security.Ticks;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

/**
 * Evaluates the real {@code @PreAuthorize} text on the Finance controller and services the way
 * Spring Security does, with the {@code @ticks} bean backed by a stub of the stored ticks.
 * One test per row of {@code docs/superpowers/plans/finance-tick-map.md}.
 */
class FinanceTickAccessTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID COMPANY = UUID.randomUUID();

    private final Map<String, Set<TickAction>> held = new HashMap<>();
    private boolean admin;

    private final Ticks ticks = new Ticks(new TickLookupPort() {
        @Override
        public EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles) {
            return new EffectiveTicks(admin, false, Map.copyOf(held), Set.of());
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

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(USER, COMPANY, "someone@acme.test",
                Set.of(role), Set.of(), "token");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        admin = Roles.COMPANY_ADMIN.equals(role) || Roles.SUPER_ADMIN.equals(role);
    }

    private void holds(String menu, TickAction... actions) {
        held.put(menu, Set.of(actions));
    }

    private boolean allowed(Class<?> type, String methodName) {
        List<Method> methods = Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName) && m.isAnnotationPresent(PreAuthorize.class))
                .toList();
        assertThat(methods).as(type.getSimpleName() + "." + methodName + " with an access check").isNotEmpty();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        DefaultMethodSecurityExpressionHandler handler = new DefaultMethodSecurityExpressionHandler();
        boolean result = true;
        for (Method method : methods) {
            EvaluationContext context = handler.createEvaluationContext(authentication, invocationOf(method));
            ((StandardEvaluationContext) context).setBeanResolver((ctx, name) -> ticks);
            Boolean value = new SpelExpressionParser()
                    .parseExpression(method.getAnnotation(PreAuthorize.class).value())
                    .getValue(context, Boolean.class);
            result &= Boolean.TRUE.equals(value);
        }
        return result;
    }

    private String check(Class<?> type, String methodName) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName) && m.isAnnotationPresent(PreAuthorize.class))
                .findFirst().orElseThrow().getAnnotation(PreAuthorize.class).value();
    }

    // ------------------------------------------------------------------ wallet reads

    @Test
    @DisplayName("wallet and summary open with Read on any Finance menu; transactions need the wallet ones")
    void readsAcceptAnyFinanceMenu() {
        signIn(Roles.OPERATOR);
        holds("finance-reports", READ);

        assertThat(allowed(BranchWalletController.class, "get")).isTrue();
        assertThat(allowed(BranchWalletController.class, "summary")).isTrue();
        assertThat(allowed(BranchWalletController.class, "transactions")).isFalse();

        held.clear();
        holds("wallet-transactions", READ);
        assertThat(allowed(BranchWalletController.class, "transactions")).isTrue();
    }

    @Test
    @DisplayName("nothing ticked: no wallet read through the API")
    void noTicksNoReads() {
        signIn(Roles.OPERATOR);

        assertThat(allowed(BranchWalletController.class, "get")).isFalse();
        assertThat(allowed(BranchWalletController.class, "companySummary")).isFalse();
    }

    @Test
    @DisplayName("every branch's summary opens with Read on Finance Report or Branch Wallet")
    void companySummaryNeedsFinanceRead() {
        signIn(Roles.OPERATOR);
        holds("finance-reports", READ);

        assertThat(allowed(BranchWalletController.class, "companySummary")).isTrue();
        assertThat(check(WalletServiceImpl.class, "companySummary")).doesNotContain("hasAnyRole");
    }

    @Test
    @DisplayName("the dashboard and booking still read the caller's own wallet without Finance ticks")
    void serviceReadsStayOpenForSystemCallers() {
        assertThat(check(WalletServiceImpl.class, "getForBranch")).isEqualTo("isAuthenticated()");
        assertThat(check(WalletServiceImpl.class, "summarise")).isEqualTo("isAuthenticated()");
    }

    // ------------------------------------------------------------------ money

    @Test
    @DisplayName("manual credit and debit need Update on Branch Wallet")
    void creditNeedsBranchWalletUpdate() {
        signIn(Roles.OPERATOR);
        holds("branch-wallet", READ, CREATE);
        assertThat(allowed(WalletServiceImpl.class, "credit")).isFalse();
        assertThat(allowed(WalletServiceImpl.class, "debit")).isFalse();

        holds("branch-wallet", UPDATE);
        assertThat(allowed(WalletServiceImpl.class, "credit")).isTrue();
        assertThat(allowed(WalletServiceImpl.class, "debit")).isTrue();
    }

    @Test
    @DisplayName("a platform operator never credits or debits a company's wallet")
    void creditAndDebitNeverPlatform() {
        signIn(Roles.SUPER_ADMIN);

        assertThat(allowed(WalletServiceImpl.class, "credit")).isFalse();
        assertThat(allowed(WalletServiceImpl.class, "debit")).isFalse();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "approve")).isFalse();
    }

    @Test
    @DisplayName("approving a top-up with only its Update box also passes the credit it makes")
    void approveCreditsWithTopupUpdateOnly() {
        signIn(Roles.OPERATOR);
        holds("topup-requests", UPDATE);

        assertThat(allowed(WalletTopupRequestServiceImpl.class, "approve")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "reject")).isTrue();
        assertThat(allowed(WalletServiceImpl.class, "creditApprovedTopup")).isTrue();
        // Deciding requests is not a licence to credit any amount with no request behind it.
        assertThat(allowed(WalletServiceImpl.class, "credit")).isFalse();
        assertThat(allowed(WalletServiceImpl.class, "debit")).isFalse();
    }

    @Test
    @DisplayName("recharge needs Create on Branch Wallet and is never a platform operator's")
    void rechargeNeedsCreateAndIsNeverPlatform() {
        signIn(Roles.OPERATOR);
        assertThat(allowed(WalletServiceImpl.class, "openRecharge")).isFalse();

        holds("branch-wallet", CREATE);
        assertThat(allowed(WalletServiceImpl.class, "openRecharge")).isTrue();
        assertThat(allowed(WalletServiceImpl.class, "completeRecharge")).isTrue();

        signIn(Roles.SUPER_ADMIN);
        assertThat(allowed(WalletServiceImpl.class, "openRecharge")).isFalse();
    }

    // ------------------------------------------------------------------ top-ups, report

    @Test
    @DisplayName("raising a top-up needs Create on Top-up Requests; listing needs Read")
    void topupBoxes() {
        signIn(Roles.OPERATOR);
        holds("branch-wallet", READ, CREATE);
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "create")).isFalse();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "search")).isFalse();

        holds("topup-requests", READ, CREATE);
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "create")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "uploadProofImage")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "search")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "getById")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "approve")).isFalse();
    }

    @Test
    @DisplayName("the recharge report opens with Read; re-checking an attempt needs Update")
    void rechargeReportBoxes() {
        signIn(Roles.OPERATOR);
        holds("wallet-recharge-report", READ);

        assertThat(allowed(WalletServiceImpl.class, "searchRechargeAttempts")).isTrue();
        assertThat(allowed(WalletServiceImpl.class, "checkRechargeAttempt")).isFalse();

        holds("wallet-recharge-report", READ, UPDATE);
        assertThat(allowed(WalletServiceImpl.class, "checkRechargeAttempt")).isTrue();
    }

    @Test
    @DisplayName("an admin passes every Finance check without ticks")
    void adminPassesEverything() {
        signIn(Roles.COMPANY_ADMIN);

        assertThat(allowed(WalletServiceImpl.class, "credit")).isTrue();
        assertThat(allowed(WalletTopupRequestServiceImpl.class, "approve")).isTrue();
        assertThat(allowed(BranchWalletController.class, "companySummary")).isTrue();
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
                return method;
            }

            @Override
            public AccessibleObject getStaticPart() {
                return method;
            }
        };
    }
}
