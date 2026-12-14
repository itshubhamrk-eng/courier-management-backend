package com.courier.modules.company.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.courier.modules.company.application.TickSwitchReportReader;
import com.courier.modules.company.application.TickSwitchReportReader.Row;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class TickSwitchReportControllerTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private final List<UUID> askedFor = new ArrayList<>();
    private final Row row = new Row("Asha Patil", null, "Pune Main", "Shipment Search", "UPDATE", "SHIPMENT", false);

    private final TickSwitchReportReader reader = companyId -> {
        askedFor.add(companyId);
        return List.of(row);
    };
    private final TickSwitchReportController controller = new TickSwitchReportController(reader);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsTheRowsOfTheCallersOwnCompanyOnly() {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "admin@x.test",
                Set.of(Roles.COMPANY_ADMIN), Set.of(), "t");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        assertThat(controller.list().data()).containsExactly(row);
        assertThat(askedFor).containsExactly(COMPANY);
    }

    @Test
    void isForCompanyAdminsOnly() throws Exception {
        PreAuthorize rule = TickSwitchReportController.class.getMethod("list").getAnnotation(PreAuthorize.class);

        assertThat(rule).isNotNull();
        assertThat(rule.value()).isEqualTo("hasRole('" + Roles.COMPANY_ADMIN + "')");
    }
}
