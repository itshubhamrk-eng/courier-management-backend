package com.courier.shared.security;

import com.courier.modules.customerbilling.application.CustomerBillingServiceImpl;
import com.courier.modules.customerpricing.api.CustomerRateController;
import com.courier.modules.customerpricing.application.BusinessCustomerDashboardServiceImpl;
import com.courier.modules.customerpricing.application.CustomerBoxRateExcelImportService;
import com.courier.modules.customerpricing.application.CustomerBoxRateServiceImpl;
import com.courier.modules.customerpricing.application.PricingZoneCopyServiceImpl;
import com.courier.modules.customerpricing.application.ZoneRateExcelImportService;
import com.courier.modules.customerpricing.application.ZoneRateServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.util.SimpleMethodInvocation;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Owner's rule 2026-12-31: TBB customer rate cards, box rates, the TBB dashboard and customer
 * invoices are Company Admin's alone. Every other role is refused — even one that was granted the
 * old CUSTOMER_RATE_* / CUSTOMER_BILLING_* / CUSTOMER_READ codes. Evaluates the real rules.
 */
class TbbRateAndBillingAccessTest {

    private static final List<Class<?>> TYPES = List.of(ZoneRateServiceImpl.class, CustomerBoxRateServiceImpl.class,
            CustomerBoxRateExcelImportService.class, ZoneRateExcelImportService.class, PricingZoneCopyServiceImpl.class,
            CustomerBillingServiceImpl.class, BusinessCustomerDashboardServiceImpl.class, CustomerRateController.class);

    /** Every grant a custom "accounts" role could have been ticked for. */
    private static final Set<String> ALL_GRANTS = Set.of("CUSTOMER_READ",
            "CUSTOMER_RATE_READ", "CUSTOMER_RATE_CREATE", "CUSTOMER_RATE_UPDATE", "CUSTOMER_RATE_DELETE",
            "PRICING_ZONE_READ", "PRICING_ZONE_CREATE", "PRICING_ZONE_UPDATE", "PRICING_ZONE_DELETE",
            "CUSTOMER_BILLING_READ", "CUSTOMER_BILLING_CREATE", "CUSTOMER_BILLING_UPDATE",
            "CUSTOMER_BILLING_DELETE", "CUSTOMER_BILLING_EXPORT", "CUSTOMER_BILLING_PRINT");

    @ParameterizedTest
    @CsvSource({
            "ZoneRateServiceImpl, getByZone", "ZoneRateServiceImpl, search", "ZoneRateServiceImpl, save",
            "ZoneRateServiceImpl, activate", "ZoneRateServiceImpl, deactivate", "ZoneRateServiceImpl, delete",
            "CustomerBoxRateServiceImpl, list", "CustomerBoxRateServiceImpl, create",
            "CustomerBoxRateServiceImpl, update", "CustomerBoxRateServiceImpl, upsert",
            "CustomerBoxRateServiceImpl, delete", "CustomerBoxRateServiceImpl, activate",
            "CustomerBoxRateServiceImpl, deactivate",
            "CustomerBoxRateExcelImportService, preview", "CustomerBoxRateExcelImportService, importRates",
            "ZoneRateExcelImportService, template", "ZoneRateExcelImportService, preview",
            "ZoneRateExcelImportService, commit", "PricingZoneCopyServiceImpl, copy",
            "CustomerBillingServiceImpl, search", "CustomerBillingServiceImpl, get", "CustomerBillingServiceImpl, unbilled", "CustomerBillingServiceImpl, unbilledShipments",
            "CustomerBillingServiceImpl, generate", "CustomerBillingServiceImpl, recordPayment",
            "BusinessCustomerDashboardServiceImpl, overview", "BusinessCustomerDashboardServiceImpl, revenueTrend",
            "CustomerRateController, calculate"})
    @DisplayName("TBB rates, box rates, billing and dashboard: Company Admin yes, everyone else no")
    void companyAdminOnly(String type, String method) {
        for (String role : List.of(Roles.BRANCH_MANAGER, Roles.HUB_MANAGER, Roles.OPERATOR, Roles.VIEWER,
                "ACCOUNTS", "FINANCE_USER")) {
            assertThat(allowed(type, method, role)).as(role + " on " + type + "." + method).isFalse();
        }
        assertThat(allowed(type, method, Roles.COMPANY_ADMIN)).as("COMPANY_ADMIN").isTrue();
    }

    @ParameterizedTest
    @CsvSource({"ZoneRateServiceImpl, calculate", "CustomerBoxRateServiceImpl, requireBoxRateCustomer"})
    @DisplayName("the in-server pricing seams stay open, so non-admin TBB bookings still price")
    void pricingSeamsStayOpen(String type, String method) {
        assertThat(allowed(type, method, Roles.OPERATOR)).isTrue();
    }

    private static boolean allowed(String type, String method, String role) {
        Class<?> cls = TYPES.stream().filter(c -> c.getSimpleName().equals(type)).findFirst().orElseThrow();
        List<Method> guarded = Arrays.stream(cls.getDeclaredMethods())
                .filter(m -> m.getName().equals(method) && m.isAnnotationPresent(PreAuthorize.class)).toList();
        assertThat(guarded).as(type + "." + method + " is guarded").isNotEmpty();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@acme.test",
                Set.of(role), ALL_GRANTS, "jti");
        var authentication = new UsernamePasswordAuthenticationToken(user, null, user.authorities());
        return guarded.stream().allMatch(m -> new PreAuthorizeAuthorizationManager()
                .authorize(() -> authentication, new SimpleMethodInvocation(new Object(), m)).isGranted());
    }
}
