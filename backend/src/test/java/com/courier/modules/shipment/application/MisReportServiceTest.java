package com.courier.modules.shipment.application;

import com.courier.modules.company.application.UserService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.company.domain.BranchRepository;
import com.courier.modules.company.domain.User;
import com.courier.modules.manifest.domain.Manifest;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.shipment.domain.MisReportRow;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentDocumentRepository;
import com.courier.modules.shipment.domain.ShipmentDocumentType;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MisReportServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2026, 12, 31);

    private final ShipmentService shipments = mock(ShipmentService.class);
    private final UserService users = mock(UserService.class);
    private final ShipmentStatusHistoryRepository history = mock(ShipmentStatusHistoryRepository.class);
    private final ManifestRepository manifests = mock(ManifestRepository.class);
    private final BranchRepository branches = mock(BranchRepository.class);
    private final ShipmentDocumentRepository documents = mock(ShipmentDocumentRepository.class);
    private final MisReportService service =
            new MisReportService(shipments, users, history, manifests, branches, documents);

    private final Branch pune = Branch.builder().branchCode("PUN").branchName("Pune Branch").city("PUNE").build();
    private final Branch hub = Branch.builder().branchCode("HUB").branchName("Rajkot Hub").city("RAJKOT").build();
    private final Branch ahmedabad = Branch.builder().branchCode("AMD").branchName("Ahmedabad Branch").city("AHMEDABAD").build();

    @BeforeEach
    void setUp() {
        CompanyContext.setCompanyId(COMPANY);
        when(users.getCurrent()).thenReturn(User.builder().branchId(pune.getId()).build());
        when(branches.findAllByIdIn(anyCollection())).thenReturn(List.of(pune, hub, ahmedabad));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        CompanyContext.clear();
    }

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@x.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private Shipment delivered() {
        return Shipment.builder()
                .shipmentNumber("1055068").bookingDate(LocalDate.of(2026, 12, 10))
                .bookingBranchId(pune.getId()).deliveryBranchId(ahmedabad.getId())
                .senderName("WELMADE").receiverName("WELMADE AHMEDABAD").toCity("AHMEDABAD")
                .numberOfPackages(1).actualWeight(new BigDecimal("3")).chargeableWeight(new BigDecimal("25"))
                .invoiceNumber("54686").invoiceValue(new BigDecimal("554545")).declaredValue(new BigDecimal("1"))
                .expectedDeliveryDate(LocalDate.of(2026, 12, 17)).status(ShipmentStatus.DELIVERED)
                .build();
    }

    private void found(Shipment... rows) {
        when(shipments.search(any(), any())).thenAnswer(inv ->
                new PageImpl<>(List.of(rows), inv.getArgument(1, Pageable.class), rows.length));
    }

    @Test
    @DisplayName("a cancelled manifest gives no location: the one before it counts")
    void skipsCancelledManifest() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = delivered();
        found(s);
        Manifest toHub = Manifest.builder().manifestNumber("M1").bookingBranchId(pune.getId()).deliveryBranchId(hub.getId()).build();
        Manifest wrong = Manifest.builder().manifestNumber("M2").bookingBranchId(hub.getId()).deliveryBranchId(ahmedabad.getId())
                .status(com.courier.modules.manifest.domain.ManifestStatus.CANCELLED).build();
        when(history.findManifestStepsForShipments(anyCollection(), eq(COMPANY))).thenReturn(List.of(
                ShipmentStatusHistory.builder().shipmentId(s.getId()).manifestId(wrong.getId())
                        .status(ShipmentStatus.DISPATCHED).changedAt(Instant.parse("2026-12-12T10:00:00Z")).build(),
                ShipmentStatusHistory.builder().shipmentId(s.getId()).manifestId(toHub.getId())
                        .status(ShipmentStatus.DISPATCHED).changedAt(Instant.parse("2026-12-11T10:00:00Z")).build()));
        when(manifests.findAllByCompanyIdAndIdIn(eq(COMPANY), anyCollection())).thenReturn(List.of(toHub, wrong));

        MisReportRow row = service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0);

        assertThat(row.manifestLocation()).isEqualTo("Rajkot Hub");
    }

    @Test
    @DisplayName("fills every MIS column: TAT in days, manifest location from the last manifest in history, POD photo")
    void mapsEveryColumn() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = delivered();
        found(s);
        Manifest first = Manifest.builder().manifestNumber("M1").bookingBranchId(pune.getId()).deliveryBranchId(ahmedabad.getId()).build();
        Manifest last = Manifest.builder().manifestNumber("M2").bookingBranchId(pune.getId()).deliveryBranchId(hub.getId()).build();
        // Newest first, as the repository returns them: the latest manifest wins.
        when(history.findManifestStepsForShipments(anyCollection(), eq(COMPANY))).thenReturn(List.of(
                ShipmentStatusHistory.builder().shipmentId(s.getId()).manifestId(last.getId())
                        .status(ShipmentStatus.DISPATCHED).changedAt(Instant.parse("2026-12-12T10:00:00Z")).build(),
                ShipmentStatusHistory.builder().shipmentId(s.getId()).manifestId(first.getId())
                        .status(ShipmentStatus.MANIFEST_CREATED).changedAt(Instant.parse("2026-12-11T10:00:00Z")).build()));
        when(manifests.findAllByCompanyIdAndIdIn(eq(COMPANY), anyCollection())).thenReturn(List.of(first, last));
        // 15 Dec 2026, 01:00 in India is still 14 Dec in UTC: the India day counts.
        when(shipments.deliveredAtFor(anyCollection())).thenReturn(Map.of(s.getId(), Instant.parse("2026-12-14T19:30:00Z")));
        when(shipments.podAssetsFor(anyCollection())).thenReturn(Map.of(s.getId(), List.of(
                ShipmentAsset.builder().shipmentId(s.getId()).assetType(ShipmentAssetType.POD).kind("PHOTO").assetUrl("u").build())));

        MisReportRow row = service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0);

        assertThat(row.shipmentId()).isEqualTo(s.getId());
        assertThat(row.bookingDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(row.awbNo()).isEqualTo("1055068");
        assertThat(row.consignorName()).isEqualTo("WELMADE");
        assertThat(row.origin()).isEqualTo("PUNE");
        assertThat(row.consigneeName()).isEqualTo("WELMADE AHMEDABAD");
        assertThat(row.location()).isEqualTo("AHMEDABAD");
        assertThat(row.manifestLocation()).isEqualTo("Rajkot Hub");
        assertThat(row.qty()).isEqualTo(1);
        assertThat(row.actualWeight()).isEqualByComparingTo("3");
        assertThat(row.chargeableWeight()).isEqualByComparingTo("25");
        assertThat(row.invoiceNo()).isEqualTo("54686");
        assertThat(row.invoiceValue()).isEqualByComparingTo("554545");
        assertThat(row.deliveryDate()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(row.tat()).isEqualTo(5L);
        assertThat(row.edd()).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(row.status()).isEqualTo(ShipmentStatus.DELIVERED);
        assertThat(row.pod()).isEqualTo(MisReportRow.PodSource.PHOTO);
    }

    @Test
    @DisplayName("not delivered, never manifested, no POD: TAT, delivery date, manifest location and POD stay blank")
    void blanksBeforeDelivery() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = delivered();
        s.setStatus(ShipmentStatus.BOOKED);
        s.setInvoiceValue(null);
        s.setToCity(null);
        found(s);
        when(history.findManifestStepsForShipments(anyCollection(), eq(COMPANY))).thenReturn(List.of());
        when(shipments.deliveredAtFor(anyCollection())).thenReturn(Map.of());
        when(shipments.podAssetsFor(anyCollection())).thenReturn(Map.of());
        when(documents.findByShipmentIdInAndDocumentTypeWithinCompany(anyCollection(), eq(ShipmentDocumentType.POD), eq(COMPANY)))
                .thenReturn(List.of());

        MisReportRow row = service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0);

        assertThat(row.tat()).isNull();
        assertThat(row.deliveryDate()).isNull();
        assertThat(row.manifestLocation()).isNull();
        assertThat(row.pod()).isNull();
        // No invoice value: the declared value stands in. No destination city: the delivery branch's city.
        assertThat(row.invoiceValue()).isEqualByComparingTo("1");
        assertThat(row.location()).isEqualTo("AHMEDABAD");
        verify(manifests, never()).findAllByCompanyIdAndIdIn(any(), anyCollection());
    }

    @Test
    @DisplayName("a POD uploaded only as a shipment document links to the documents page")
    void podDocument() {
        signedIn(Roles.COMPANY_ADMIN);
        Shipment s = delivered();
        found(s);
        when(history.findManifestStepsForShipments(anyCollection(), eq(COMPANY))).thenReturn(List.of());
        when(shipments.deliveredAtFor(anyCollection())).thenReturn(Map.of());
        when(shipments.podAssetsFor(anyCollection())).thenReturn(Map.of());
        when(documents.findByShipmentIdInAndDocumentTypeWithinCompany(anyCollection(), eq(ShipmentDocumentType.POD), eq(COMPANY)))
                .thenReturn(List.of(ShipmentDocument.builder().shipmentId(s.getId()).documentType(ShipmentDocumentType.POD)
                        .documentName("pod.pdf").documentUrl("u").build()));

        assertThat(service.search(FROM, TO, null, null, PageRequest.of(0, 20)).getContent().get(0).pod())
                .isEqualTo(MisReportRow.PodSource.DOCUMENT);
    }

    @Test
    @DisplayName("a branch user is pinned to their own booking branch; cancelled bookings are left out; customer group is passed on")
    void branchUserScope() {
        signedIn(Roles.BRANCH_MANAGER);
        found();
        UUID customer = UUID.randomUUID();

        service.search(FROM, TO, customer, hub.getId(), PageRequest.of(0, 20));

        ArgumentCaptor<ShipmentCriteria> criteria = ArgumentCaptor.forClass(ShipmentCriteria.class);
        verify(shipments).search(criteria.capture(), any());
        assertThat(criteria.getValue().bookingBranchId()).isEqualTo(pune.getId());
        assertThat(criteria.getValue().statuses()).doesNotContain(ShipmentStatus.CANCELLED).contains(ShipmentStatus.DELIVERED);
        assertThat(criteria.getValue().bookingDateFrom()).isEqualTo(FROM);
        assertThat(criteria.getValue().bookingDateTo()).isEqualTo(TO);
        assertThat(criteria.getValue().parentCustomerId()).isEqualTo(customer);
    }

    @Test
    @DisplayName("a company admin may pick any branch, or none for the whole company")
    void adminScope() {
        signedIn(Roles.COMPANY_ADMIN);
        found();

        service.search(FROM, TO, null, hub.getId(), PageRequest.of(0, 20));
        service.search(FROM, TO, null, null, PageRequest.of(0, 20));

        ArgumentCaptor<ShipmentCriteria> criteria = ArgumentCaptor.forClass(ShipmentCriteria.class);
        verify(shipments, org.mockito.Mockito.times(2)).search(criteria.capture(), any());
        assertThat(criteria.getAllValues().get(0).bookingBranchId()).isEqualTo(hub.getId());
        assertThat(criteria.getAllValues().get(1).bookingBranchId()).isNull();
    }

    @Test
    @DisplayName("both booking dates are required, in order, and at most 366 days apart")
    void dateRangeRules() {
        signedIn(Roles.COMPANY_ADMIN);
        Pageable p = PageRequest.of(0, 20);
        assertThatThrownBy(() -> service.search(null, TO, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(FROM, null, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(TO, FROM, null, null, p)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.search(FROM, FROM.plusDays(366), null, null, p)).isInstanceOf(BusinessRuleException.class);
        found();
        service.search(FROM, FROM.plusDays(365), null, null, p);
    }
}
