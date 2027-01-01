package com.courier.shared.security;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * What the mobile app may do for a user who is assigned to a branch or hub.
 *
 * <p>In the app the assignment alone decides: such a user can do every branch operation there,
 * whatever their role or permission ticks. The website is not affected: a session opened there
 * carries only the user's own permissions.
 *
 * <p>The app names itself in the login request's {@code deviceName}, which is kept on the
 * session, so a token refresh reaches the same answer. That name is supplied by the client and
 * is not proof of the app. It does not need to be: anyone who could fake it holds the user's
 * password and could sign in to the app itself.
 */
public final class MobileOperations {

    /** The {@code deviceName} the app sends when signing in. */
    public static final String APP_DEVICE_NAME = "Ambox (Android)";

    /** Marks an app session, for checks that would otherwise ask for a role or a tick. */
    public static final String AUTHORITY = "MOBILE_OPERATIONS";

    /** Booking to delivery. Money, staff, settings and deletions stay with the user's role. */
    public static final Set<String> PERMISSIONS = Set.of(
            "DASHBOARD_READ", "BRANCH_READ", "HUB_READ", "MASTER_DATA_READ",
            "RATE_MASTER_READ", "RATE_MASTER_CALCULATE",
            "CUSTOMER_READ", "CUSTOMER_SEARCH", "CUSTOMER_CREATE", "CUSTOMER_UPDATE",
            "ADDRESS_READ", "ADDRESS_CREATE", "ADDRESS_UPDATE",
            "SHIPMENT_READ", "SHIPMENT_SEARCH", "SHIPMENT_CREATE", "SHIPMENT_UPDATE",
            "SHIPMENT_PRINT", "SHIPMENT_UPLOAD",
            // Booking above the E-Way Bill limit saves the bill with the shipment.
            "EWAY_BILL_CREATE",
            "MANIFEST_READ", "MANIFEST_SEARCH", "MANIFEST_CREATE", "MANIFEST_UPDATE",
            "MANIFEST_PRINT", "MANIFEST_DISPATCH", "MANIFEST_RECEIVE",
            "HUB_IN_SCAN", "HUB_OUT_SCAN", "HUB_EXCEPTION_MANAGE",
            "VEHICLE_READ", "VEHICLE_CREATE", "DRIVER_READ",
            "DELIVERY_READ", "DELIVERY_SEARCH", "DELIVERY_CREATE", "DELIVERY_UPDATE",
            "DELIVERY_ASSIGN", "DELIVERY_DISPATCH", "DELIVERY_DELIVER", "DELIVERY_UPLOAD",
            "PICKUP_READ", "TRACKING_READ", "TRACKING_CREATE");

    private static final Set<String> NOT_STAFF = Set.of(Roles.CUSTOMER, Roles.DRIVER);

    private MobileOperations() {
    }

    /**
     * {@code permissions}, plus every operation when this is an app session of a staff user with
     * a branch or hub.
     */
    public static Set<String> addTo(Set<String> permissions, String deviceName, Set<String> roles,
                                    UUID branchId, UUID hubId) {
        boolean assigned = branchId != null || hubId != null;
        if (!assigned || !APP_DEVICE_NAME.equals(deviceName) || !Collections.disjoint(roles, NOT_STAFF)) {
            return permissions;
        }
        Set<String> all = new HashSet<>(permissions);
        all.addAll(PERMISSIONS);
        all.add(AUTHORITY);
        return Collections.unmodifiableSet(all);
    }
}
