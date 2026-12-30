package com.courier.modules.crossing.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.User;
import com.courier.modules.crossing.domain.HubReceivedQueries;
import com.courier.modules.crossing.domain.HubReceivedQueries.DispatchLeg;
import com.courier.modules.crossing.domain.HubReceivedQueries.Filter;
import com.courier.modules.crossing.domain.HubReceivedQueries.ManifestRef;
import com.courier.modules.crossing.domain.HubReceivedQueries.ReceivedScan;
import com.courier.modules.crossing.domain.HubReceivedQueries.Totals;
import com.courier.shared.activity.application.ActivityActorResolver;
import com.courier.shared.activity.application.ActivityActorResolver.ActivityActor;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Hub Reports — "Shipments Received at Hub": hub scoping, India-day range, row assembly. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HubReportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID MY_HUB = UUID.randomUUID();
    private static final UUID OTHER_HUB = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 30);

    @Mock private HubReceivedQueries queries;
    @Mock private UserService userService;
    @Mock private ActivityActorResolver actors;

    private HubReportService service;

    @BeforeEach
    void setUp() {
        service = new HubReportService(queries, userService, actors);
        CompanyContext.setCompanyId(COMPANY);
        when(queries.received(any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(queries.totals(any())).thenReturn(new Totals(0, 0, BigDecimal.ZERO));
        when(queries.dispatchLegs(any(), anyCollection())).thenReturn(List.of());
        when(queries.manifests(any(), anyCollection())).thenReturn(List.of());
        when(actors.resolve(anyCollection())).thenReturn(Map.of());
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void signInAs(String role, UUID branchId) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "x@test.com", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
        User me = new User();
        me.assignBranch(branchId);
        when(userService.getCurrent()).thenReturn(me);
    }

    private Filter capturedFilter() {
        ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
        verify(queries).received(filter.capture(), any());
        return filter.getValue();
    }

    @Test
    @DisplayName("a hub login asking for another hub still only gets its own hub")
    void hubLoginIsForcedToOwnHub() {
        signInAs(Roles.HUB_MANAGER, MY_HUB);

        service.received(OTHER_HUB, DAY, DAY, null, PageRequest.of(0, 20));

        assertThat(capturedFilter().hubBranchId()).isEqualTo(MY_HUB);
    }

    @Test
    @DisplayName("the totals are forced to the hub login's own hub too")
    void totalsForcedToOwnHub() {
        signInAs(Roles.HUB_MANAGER, MY_HUB);

        service.receivedTotals(OTHER_HUB, DAY, DAY, null);

        ArgumentCaptor<Filter> filter = ArgumentCaptor.forClass(Filter.class);
        verify(queries).totals(filter.capture());
        assertThat(filter.getValue().hubBranchId()).isEqualTo(MY_HUB);
    }

    @Test
    @DisplayName("a hub login with no branch is refused")
    void hubLoginWithoutBranchRefused() {
        signInAs(Roles.HUB_MANAGER, null);

        assertThatThrownBy(() -> service.received(OTHER_HUB, DAY, DAY, null, PageRequest.of(0, 20)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("a company admin may pick any hub, and must pick one")
    void adminPicksAnyHub() {
        signInAs(Roles.COMPANY_ADMIN, null);

        service.received(OTHER_HUB, DAY, DAY, null, PageRequest.of(0, 20));
        assertThat(capturedFilter().hubBranchId()).isEqualTo(OTHER_HUB);

        assertThatThrownBy(() -> service.received(null, DAY, DAY, null, PageRequest.of(0, 20)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("the date range is whole India days, the end day included, and the company is bound")
    void rangeIsIndiaDays() {
        signInAs(Roles.HUB_MANAGER, MY_HUB);

        service.received(null, LocalDate.of(2026, 12, 29), DAY, "  shp-1 ", PageRequest.of(0, 20));

        Filter f = capturedFilter();
        assertThat(f.companyId()).isEqualTo(COMPANY);
        assertThat(f.from()).isEqualTo(Instant.parse("2026-12-28T18:30:00Z"));
        assertThat(f.to()).isEqualTo(Instant.parse("2026-12-30T18:30:00Z"));
        assertThat(f.search()).isEqualTo("shp-1");
    }

    @Test
    @DisplayName("a range that ends before it starts is refused")
    void backwardsRangeRefused() {
        signInAs(Roles.HUB_MANAGER, MY_HUB);

        assertThatThrownBy(() -> service.received(null, DAY, DAY.minusDays(1), null, PageRequest.of(0, 20)))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    @DisplayName("each row carries the manifest it came on, the branch that sent it and who received it")
    void rowsAreAssembled() {
        signInAs(Roles.HUB_MANAGER, MY_HUB);
        UUID shipment = UUID.randomUUID();
        UUID crossingShipment = UUID.randomUUID();
        UUID manifest = UUID.randomUUID();
        UUID crossingManifest = UUID.randomUUID();
        UUID origin = UUID.randomUUID();
        UUID receiver = UUID.randomUUID();
        Instant received = Instant.parse("2026-12-30T06:00:00Z");
        ReceivedScan direct = new ReceivedScan(UUID.randomUUID(), received, shipment, "SHP-1", "AWB1", manifest,
                "Pune", UUID.randomUUID(), 3, new BigDecimal("12.000"), receiver);
        // A crossing-hub receive writes no manifest id; it comes from the dispatch leg before it.
        ReceivedScan crossing = new ReceivedScan(UUID.randomUUID(), received, crossingShipment, "SHP-2", "AWB2", null,
                "Nagpur", UUID.randomUUID(), 1, new BigDecimal("2.000"), receiver);
        when(queries.received(any(), any())).thenReturn(new PageImpl<>(List.of(direct, crossing)));
        when(queries.dispatchLegs(eq(COMPANY), anyCollection())).thenReturn(List.of(
                new DispatchLeg(shipment, received.minusSeconds(3600), origin, manifest),
                new DispatchLeg(crossingShipment, received.minusSeconds(7200), origin, crossingManifest),
                // A later leg (after this receive) must not be picked.
                new DispatchLeg(crossingShipment, received.plusSeconds(3600), MY_HUB, UUID.randomUUID())));
        when(queries.manifests(eq(COMPANY), anyCollection())).thenReturn(List.of(
                new ManifestRef(manifest, "MFT-1", origin), new ManifestRef(crossingManifest, "MFT-2", origin)));
        when(actors.resolve(anyCollection())).thenReturn(Map.of(receiver, new ActivityActor("Ravi Patil", "Hub")));

        var page = service.received(null, DAY, DAY, null, PageRequest.of(0, 20));

        assertThat(page.getContent()).extracting(HubReceivedRow::manifestNumber).containsExactly("MFT-1", "MFT-2");
        assertThat(page.getContent()).extracting(HubReceivedRow::fromBranchId).containsExactly(origin, origin);
        assertThat(page.getContent()).extracting(HubReceivedRow::receivedByName)
                .containsExactly("Ravi Patil", "Ravi Patil");
        assertThat(page.getContent().get(0).boxes()).isEqualTo(3);
        assertThat(page.getContent().get(0).weight()).isEqualByComparingTo("12");
    }
}
