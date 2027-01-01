package com.courier.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.application.UserServiceImpl;
import com.courier.modules.crossing.application.CrossingServiceImpl;
import com.courier.modules.crossing.application.HubOperationsServiceImpl;
import com.courier.modules.customer.application.CustomerServiceImpl;
import com.courier.modules.ewaybill.application.EwayBillServiceImpl;
import com.courier.modules.manifest.application.ManifestServiceImpl;
import com.courier.modules.manifest.application.VehicleServiceImpl;
import com.courier.modules.pod.application.PodVerificationServiceImpl;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.method.PreAuthorizeAuthorizationManager;
import org.springframework.security.util.SimpleMethodInvocation;

/**
 * Evaluates the real access rule of each service step behind an app operation, including the
 * ones reached from inside another service, for a user whose role allows none of them.
 */
class MobileOperationsAccessTest {

    private static final List<Class<?>> SERVICES = List.of(UserServiceImpl.class, CrossingServiceImpl.class,
            HubOperationsServiceImpl.class, CustomerServiceImpl.class, ManifestServiceImpl.class,
            VehicleServiceImpl.class, PodVerificationServiceImpl.class, EwayBillServiceImpl.class,
            com.courier.modules.shipment.application.ShipmentServiceImpl.class);

    @ParameterizedTest
    @CsvSource({
            "CustomerServiceImpl, create", "CustomerServiceImpl, update",
            "VehicleServiceImpl, createHired",
            // Booking runs these when the invoice value needs an E-Way Bill, or one was typed.
            "EwayBillServiceImpl, generatePartAForShipment", "EwayBillServiceImpl, upsertForShipment",
            "ManifestServiceImpl, create", "ManifestServiceImpl, dispatch",
            "CrossingServiceImpl, createLegs", "CrossingServiceImpl, arriveAt",
            "HubOperationsServiceImpl, outScan", "HubOperationsServiceImpl, raiseException",
            "ShipmentServiceImpl, attachToManifest", "ShipmentServiceImpl, inScan",
            "ShipmentServiceImpl, assignOutForDelivery", "ShipmentServiceImpl, deliver",
            "ShipmentServiceImpl, recordFailedDelivery", "ShipmentServiceImpl, uploadPodFile",
            "ShipmentServiceImpl, attachPodAsset", "ShipmentServiceImpl, requestDeliveryDispatchOtp",
            "ManifestServiceImpl, requestDispatchOtp",
            "UserServiceImpl, search", "UserServiceImpl, getById",
            "PodVerificationServiceImpl, verify"})
    void appSessionMayUseIt(String service, String method) {
        assertThat(allowed(service, method, appPermissions())).isTrue();
        // The same user on the website is still held to the role.
        assertThat(allowed(service, method, Set.of())).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"UserServiceImpl, create", "UserServiceImpl, update", "UserServiceImpl, listRoles",
            "PodVerificationServiceImpl, review", "ShipmentServiceImpl, overrideStatus"})
    void adminWorkStaysClosed(String service, String method) {
        assertThat(allowed(service, method, appPermissions())).isFalse();
    }

    private static Set<String> appPermissions() {
        return MobileOperations.addTo(Set.of(), MobileOperations.APP_DEVICE_NAME, Set.of(), UUID.randomUUID(), null);
    }

    /** True when every guarded overload of the method lets the user in. */
    private static boolean allowed(String service, String method, Set<String> permissions) {
        Class<?> type = SERVICES.stream().filter(c -> c.getSimpleName().equals(service)).findFirst().orElseThrow();
        List<Method> guarded = Arrays.stream(type.getDeclaredMethods())
                .filter(m -> m.getName().equals(method) && m.isAnnotationPresent(PreAuthorize.class)).toList();
        assertThat(guarded).as(service + "." + method).isNotEmpty();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(), "u@acme.test",
                Set.of("ACCOUNTS"), permissions, "jti");
        var authentication = new UsernamePasswordAuthenticationToken(user, null, user.authorities());
        return guarded.stream().allMatch(m -> new PreAuthorizeAuthorizationManager()
                .authorize(() -> authentication, new SimpleMethodInvocation(new Object(), m)).isGranted());
    }
}
