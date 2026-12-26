package com.courier.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.domain.DefaultRoleCatalog;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MobileOperationsTest {

    private static final UUID PLACE = UUID.randomUUID();
    private static final Set<String> OWN = Set.of("REPORT_READ");

    @Test
    void appLoginWithBranchGetsEveryOperation() {
        Set<String> got = MobileOperations.addTo(OWN, "Ambox (Android)", Set.of(), PLACE, null);

        assertThat(got).contains("REPORT_READ", "MOBILE_OPERATIONS",
                "SHIPMENT_CREATE", "MANIFEST_CREATE", "MANIFEST_DISPATCH", "MANIFEST_RECEIVE",
                "HUB_IN_SCAN", "HUB_OUT_SCAN", "DELIVERY_ASSIGN", "DELIVERY_DELIVER", "DELIVERY_UPLOAD");
    }

    @Test
    void appLoginWithHubGetsEveryOperation() {
        assertThat(MobileOperations.addTo(OWN, "Ambox (Android)", Set.of(), null, PLACE))
                .contains("MOBILE_OPERATIONS", "MANIFEST_CREATE", "HUB_OUT_SCAN");
    }

    @Test
    void nothingIsAddedWithoutBranchOrHub() {
        assertThat(MobileOperations.addTo(OWN, "Ambox (Android)", Set.of(), null, null)).isEqualTo(OWN);
    }

    @Test
    void websiteLoginsKeepTheirOwnPermissions() {
        assertThat(MobileOperations.addTo(OWN, null, Set.of(), PLACE, null)).isEqualTo(OWN);
        assertThat(MobileOperations.addTo(OWN, "Chrome", Set.of(), PLACE, null)).isEqualTo(OWN);
    }

    @Test
    void customersAndDriversGetNothing() {
        for (String role : Set.of(Roles.CUSTOMER, Roles.DRIVER)) {
            assertThat(MobileOperations.addTo(OWN, "Ambox (Android)", Set.of(role), PLACE, null)).isEqualTo(OWN);
        }
    }

    @Test
    void onlyRealOperationalCodesAreGranted() {
        assertThat(DefaultRoleCatalog.PLATFORM_PERMISSION_CODES).containsAll(MobileOperations.PERMISSIONS);
        // Money, staff and settings stay with the role.
        assertThat(MobileOperations.PERMISSIONS).isNotEmpty().noneMatch(code -> code.matches(
                "(WALLET|PAYMENT|INVOICE|USER|ROLE|PERMISSION|MENU|SETTINGS|COMPANY)_.*|.*_DELETE"));
    }
}
