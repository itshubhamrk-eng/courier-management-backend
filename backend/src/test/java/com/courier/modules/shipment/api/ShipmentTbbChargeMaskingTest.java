package com.courier.modules.shipment.api;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.api.dto.CreateShipmentRequest;
import com.courier.modules.shipment.api.dto.ShipmentChargeResponse;
import com.courier.modules.shipment.api.dto.ShipmentPreviewResponse;
import com.courier.modules.shipment.api.dto.ShipmentSearchRequest;
import com.courier.modules.shipment.api.dto.ShipmentSummaryResponse;
import com.courier.modules.shipment.application.ShipmentActivityService;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.UserLookupPort;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * "Only admin can see TBB customer charges" (owner, 2026-12-31): the shipment endpoints return
 * no money for a TBB shipment to anyone but Company Admin, and are unchanged otherwise.
 */
class ShipmentTbbChargeMaskingTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();

    private final ShipmentService service = mock(ShipmentService.class);
    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final TbbChargeVisibility visibility = new TbbChargeVisibility(modes);
    private final ShipmentMapper mapper = new ShipmentMapper(mock(UserLookupPort.class), visibility);
    private final ShipmentController controller = new ShipmentController(service,
            mock(ShipmentActivityService.class), mapper, mock(PincodeCoverageLookupPort.class), visibility);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void signIn(String role) {
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@acme.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.authorities()));
        when(modes.findTbbModeIds(COMPANY)).thenReturn(List.of(TBB));
    }

    private static Shipment shipment(UUID paymentModeId) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setPaymentModeId(paymentModeId);
        s.setShipmentNumber("S-" + s.getId());
        return s;
    }

    private static ShipmentCharge charge(UUID shipmentId) {
        return ShipmentCharge.builder().shipmentId(shipmentId)
                .freight(new BigDecimal("500")).gstAmount(new BigDecimal("90"))
                .netAmount(new BigDecimal("590")).totalCommission(new BigDecimal("50")).build();
    }

    private ShipmentChargeResponse chargesOf(Shipment s) {
        when(service.getById(s.getId())).thenReturn(s);
        when(service.getCharges(s.getId())).thenReturn(new ShipmentService.ShipmentCharges(
                charge(s.getId()), "R1", "RATE1", List.of()));
        return controller.getCharges(s.getId()).data();
    }

    @Test
    @DisplayName("a branch user gets no money for a TBB shipment's charge breakup")
    void tbbChargesHiddenFromNonAdmin() {
        signIn(Roles.BRANCH_MANAGER);

        ShipmentChargeResponse r = chargesOf(shipment(TBB));

        assertThat(r.chargesHidden()).isTrue();
        assertThat(r.freight()).isNull();
        assertThat(r.gstAmount()).isNull();
        assertThat(r.netAmount()).isNull();
        assertThat(r.totalCommission()).isNull();
        assertThat(r.applicableChargeLines()).isEmpty();
    }

    @Test
    @DisplayName("a branch user still gets a PAID shipment's charges")
    void paidChargesShownToNonAdmin() {
        signIn(Roles.OPERATOR);

        ShipmentChargeResponse r = chargesOf(shipment(PAID));

        assertThat(r.chargesHidden()).isFalse();
        assertThat(r.netAmount()).isEqualByComparingTo("590");
    }

    @Test
    @DisplayName("Company Admin gets a TBB shipment's charges")
    void adminSeesTbbCharges() {
        signIn(Roles.COMPANY_ADMIN);

        ShipmentChargeResponse r = chargesOf(shipment(TBB));

        assertThat(r.chargesHidden()).isFalse();
        assertThat(r.freight()).isEqualByComparingTo("500");
    }

    @Test
    @DisplayName("the shipment list masks TBB rows only, for a non-admin")
    void listMasksTbbRows() {
        signIn(Roles.BRANCH_MANAGER);
        Shipment tbb = shipment(TBB);
        Shipment paid = shipment(PAID);
        when(service.search(any(), any())).thenReturn(new PageImpl<>(List.of(tbb, paid)));
        when(service.netAmountsFor(anyList())).thenReturn(Map.of(
                tbb.getId(), new BigDecimal("590"), paid.getId(), new BigDecimal("120")));
        when(service.chargesFor(anyList())).thenReturn(Map.of(
                tbb.getId(), charge(tbb.getId()), paid.getId(), charge(paid.getId())));

        List<ShipmentSummaryResponse> rows = controller.list(emptySearch(), PageRequest.of(0, 20))
                .data().content();

        ShipmentSummaryResponse tbbRow = rows.get(0);
        assertThat(tbbRow.chargesHidden()).isTrue();
        assertThat(tbbRow.netAmount()).isNull();
        assertThat(tbbRow.totalCommission()).isNull();
        assertThat(rows.get(1).chargesHidden()).isFalse();
        assertThat(rows.get(1).netAmount()).isEqualByComparingTo("120");
    }

    @Test
    @DisplayName("a TBB booking preview is still priced but returns no money to a non-admin")
    void previewMaskedForNonAdminTbb() {
        signIn(Roles.OPERATOR);
        CreateShipmentRequest request = mock(CreateShipmentRequest.class);
        when(request.paymentModeId()).thenReturn(TBB);
        when(service.preview(any())).thenReturn(preview());

        ShipmentPreviewResponse r = controller.preview(request).data();

        assertThat(r.chargesHidden()).isTrue();
        assertThat(r.ratePerKg()).isNull();
        assertThat(r.charges().netAmount()).isNull();
        assertThat(r.chargeableWeight()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("Rate Not Setup: rateNotSet stays on the preview even when its money is hidden")
    void previewKeepsRateNotSetWhenHidden() {
        signIn(Roles.OPERATOR);
        CreateShipmentRequest request = mock(CreateShipmentRequest.class);
        when(request.paymentModeId()).thenReturn(TBB);
        ShipmentService.ShipmentPreview p = preview();
        when(service.preview(any())).thenReturn(new ShipmentService.ShipmentPreview(p.actualWeight(),
                p.volumetricWeight(), p.chargeableWeight(), p.destinationCityName(), p.weightSlabLabel(),
                p.ratePerKg(), false, null, null, p.charges(), true));

        ShipmentPreviewResponse r = controller.preview(request).data();

        assertThat(r.chargesHidden()).isTrue();
        assertThat(r.rateNotSet()).isTrue();
    }

    @Test
    @DisplayName("Rate Not Setup: a flagged shipment's list row says rateNotSet, also when its money is hidden")
    void listRowCarriesRateNotSet() {
        signIn(Roles.BRANCH_MANAGER);
        Shipment tbb = shipment(TBB);
        tbb.setRateNotSet(true);
        when(service.search(any(), any())).thenReturn(new PageImpl<>(List.of(tbb)));
        when(service.netAmountsFor(anyList())).thenReturn(Map.of(tbb.getId(), BigDecimal.ZERO));
        when(service.chargesFor(anyList())).thenReturn(Map.of(tbb.getId(), charge(tbb.getId())));

        ShipmentSummaryResponse row = controller.list(emptySearch(), PageRequest.of(0, 20)).data().content().get(0);

        assertThat(row.chargesHidden()).isTrue();
        assertThat(row.rateNotSet()).isTrue();
    }

    @Test
    @DisplayName("Company Admin's TBB booking preview shows the price")
    void previewShownToAdmin() {
        signIn(Roles.COMPANY_ADMIN);
        CreateShipmentRequest request = mock(CreateShipmentRequest.class);
        when(request.paymentModeId()).thenReturn(TBB);
        when(service.preview(any())).thenReturn(preview());

        ShipmentPreviewResponse r = controller.preview(request).data();

        assertThat(r.chargesHidden()).isFalse();
        assertThat(r.ratePerKg()).isEqualByComparingTo("50");
        assertThat(r.charges().netAmount()).isEqualByComparingTo("590");
    }

    @Test
    @DisplayName("manifest shipment rows go through the same mask")
    void manifestRowsMasked() {
        signIn(Roles.HUB_MANAGER);
        Shipment tbb = shipment(TBB);
        Shipment paid = shipment(PAID);

        List<ShipmentSummaryResponse> rows = mapper.hideTbbMoney(List.of(
                mapper.toSummary(tbb, new BigDecimal("590"), charge(tbb.getId()), null, null, null, null),
                mapper.toSummary(paid, new BigDecimal("120"), charge(paid.getId()), null, null, null, null)));

        assertThat(rows.get(0).netAmount()).isNull();
        assertThat(rows.get(0).chargesHidden()).isTrue();
        assertThat(rows.get(1).netAmount()).isEqualByComparingTo("120");
    }

    @Test
    @DisplayName("a DRS sheet shows no amount for a TBB shipment to a non-admin")
    void drsRowsMasked() {
        signIn(Roles.BRANCH_MANAGER);
        var row = new ShipmentService.DrsShipmentRow(UUID.randomUUID(), "S1", "T1", "R", "A", "9", TBB,
                new BigDecimal("590"), null, null, null, null, null, 1, BigDecimal.ONE, "Sender");
        var paidRow = new ShipmentService.DrsShipmentRow(UUID.randomUUID(), "S2", "T2", "R", "A", "9", PAID,
                new BigDecimal("120"), null, null, null, null, null, 1, BigDecimal.ONE, "Sender");

        var detail = mapper.toResponse(new ShipmentService.DrsDetail(null, "D", "9", UUID.randomUUID(),
                java.time.LocalDate.now(), "DRS1", List.of(row, paidRow), null, null, List.of()));

        assertThat(detail.shipments().get(0).netAmount()).isNull();
        assertThat(detail.shipments().get(0).senderName()).isEqualTo("Sender");
        assertThat(detail.shipments().get(0).chargesHidden()).isTrue();
        assertThat(detail.shipments().get(1).netAmount()).isEqualByComparingTo("120");
    }

    private static ShipmentService.ShipmentPreview preview() {
        return new ShipmentService.ShipmentPreview(BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, "Pune",
                "0-10", new BigDecimal("50"), false, null, null,
                new ShipmentService.ShipmentCharges(charge(null), "R1", "RATE1", List.of()));
    }

    private static ShipmentSearchRequest emptySearch() {
        return mock(ShipmentSearchRequest.class);
    }
}
