package com.courier.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.company.domain.DefaultRoleCatalog;
import com.courier.modules.pod.application.PodVerificationServiceImpl;
import com.courier.modules.shipment.application.ShipmentServiceImpl;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.util.SimpleMethodInvocation;

/**
 * A hub manager runs a DRS at its own hub the way a branch manager does at its branch: every
 * service step behind Pending Delivery, Generate DRS and Delivery lets the catalogue's
 * HUB_MANAGER grants in. Evaluates the real {@code @PreAuthorize} rule of each step.
 */
class HubManagerDrsAccessTest {

    private static final List<Class<?>> SERVICES = List.of(ShipmentServiceImpl.class, UserServiceImpl.class,
            PodVerificationServiceImpl.class);

    @ParameterizedTest
    @CsvSource({
            "ShipmentServiceImpl, assignOutForDelivery", "ShipmentServiceImpl, requireVendor",
            "ShipmentServiceImpl, setDrsVendor", "ShipmentServiceImpl, setDrsHireCharge",
            "ShipmentServiceImpl, requestDeliveryDispatchOtp", "ShipmentServiceImpl, verifyDeliveryDispatchOtp",
            "ShipmentServiceImpl, deliver", "ShipmentServiceImpl, recordFailedDelivery",
            "ShipmentServiceImpl, uploadPodFile", "ShipmentServiceImpl, attachPodAsset",
            "ShipmentServiceImpl, listDrs", "ShipmentServiceImpl, getDrsDetail",
            "UserServiceImpl, search",
            // Delivery stores the POD photo before closing the shipment.
            "PodVerificationServiceImpl, verify"})
    void hubManagerMayRunTheDrs(String service, String method) {
        assertThat(allowed(service, method, hubManagerGrants())).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"PodVerificationServiceImpl, review", "ShipmentServiceImpl, overrideStatus"})
    void companyLevelDecisionsStayClosed(String service, String method) {
        assertThat(allowed(service, method, hubManagerGrants())).isFalse();
    }

    @Test
    void withoutTheDeliveryGrantsGenerateDrsIsRefused() {
        Set<String> old = new HashSet<>(hubManagerGrants());
        old.removeIf(code -> code.startsWith("DELIVERY_"));

        assertThat(allowed("ShipmentServiceImpl", "assignOutForDelivery", old)).isFalse();
    }

    private static Set<String> hubManagerGrants() {
        return DefaultRoleCatalog.definitions().stream()
                .filter(d -> d.code().equals(DefaultRoleCatalog.HUB_MANAGER)).findFirst().orElseThrow()
                .permissions();
    }

    /** True when every guarded overload of the method lets a HUB_MANAGER with these grants in. */
    private static boolean allowed(String service, String method, Set<String> permissions) {
        Class<?> type = SERVICES.stream().filter(c -> c.getSimpleName().equals(service)).findFirst().orElseThrow();
        List<Method> guarded = Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.getName().equals(method) && m.isAnnotationPresent(PreAuthorize.class)).toList();
        assertThat(guarded).as(service + "." + method).isNotEmpty();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "hub@acme.test",
                Set.of(Roles.HUB_MANAGER), permissions, "jti");
        var authentication = new UsernamePasswordAuthenticationToken(user, null, user.authorities());
        return guarded.stream().allMatch(m -> new PreAuthorizeAuthorizationManager()
                .authorize(() -> authentication, new SimpleMethodInvocation(new Object(), m)).isGranted());
    }
}
