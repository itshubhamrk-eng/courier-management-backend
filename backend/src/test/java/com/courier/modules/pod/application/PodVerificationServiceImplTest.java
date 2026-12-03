package com.courier.modules.pod.application;

import com.courier.modules.pod.application.provider.PodAnalysisRequest;
import com.courier.modules.pod.application.provider.PodAnalysisResult;
import com.courier.modules.pod.application.provider.PodProviderUnavailableException;
import com.courier.modules.pod.application.provider.PodVerificationProvider;
import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PodVerificationServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID SHIPMENT_ID = UUID.randomUUID();

    @Mock private PodVerificationRepository podVerificationRepository;
    @Mock private ShipmentService shipmentService;
    @Mock private PodVerificationProvider provider;
    @Mock private AuditService auditService;

    private PodVerificationProperties properties;
    private PodVerificationServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new PodVerificationProperties();
        service = new PodVerificationServiceImpl(podVerificationRepository, shipmentService, provider,
                properties, auditService);
        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.BRANCH_MANAGER);

        Shipment shipment = outForDeliveryShipment();
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(shipment);
        when(shipmentService.uploadPodFile(eq(SHIPMENT_ID), any())).thenReturn("https://store/pod/photo.jpg");
        when(shipmentService.attachPodAsset(eq(SHIPMENT_ID), anyString(), anyString()))
                .thenAnswer(i -> asset(i.getArgument(1)));
        when(podVerificationRepository.findDuplicatesWithinCompany(eq(COMPANY), anyString(), eq(SHIPMENT_ID)))
                .thenReturn(List.of());
        when(podVerificationRepository.save(any(PodVerification.class))).thenAnswer(i -> i.getArgument(0));
        when(provider.providerName()).thenReturn("heuristic-local");
        when(provider.modelName()).thenReturn("structural-v1");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ verify

    @Test
    @DisplayName("a delivery upload lands PENDING with no AI analysis — a human reviews it")
    void deliveryUploadLandsPendingWithoutAiAnalysis() {
        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
        assertThat(saved.getVerificationScore()).isZero();
        assertThat(saved.getAiProvider()).isEqualTo("none");
        verify(provider, never()).analyze(any());
        verify(shipmentService).uploadPodFile(eq(SHIPMENT_ID), any());
        verify(shipmentService).attachPodAsset(eq(SHIPMENT_ID), eq("PHOTO"), anyString());
        // Commission only ever credits on a human/company approval (review()/uploadByCompany()),
        // never straight off verify() any more.
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("a missing signature is recorded on the result, not itself a refusal")
    void missingSignatureRecorded() {
        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.isSignatureDetected()).isFalse();
        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
    }

    @Test
    @DisplayName("a duplicate-hash match is noted for the reviewer and still lands PENDING")
    void duplicateSuspectedStillPending() {
        when(podVerificationRepository.findDuplicatesWithinCompany(eq(COMPANY), anyString(), eq(SHIPMENT_ID)))
                .thenReturn(List.of(mockExisting()));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
        assertThat(saved.reasons()).contains("Same photo was already used on another shipment.");
        verify(provider, never()).analyze(any());
    }

    @Test
    @DisplayName("verification is refused off an OUT_FOR_DELIVERY status")
    void wrongStatusRefused() {
        Shipment booked = outForDeliveryShipment();
        booked.setStatus(ShipmentStatus.BOOKED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(booked);

        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, command("Ramesh")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("OUT_FOR_DELIVERY");
        verify(provider, never()).analyze(any());
    }

    @Test
    @DisplayName("a missing photo is refused before any AI call")
    void missingPhotoRefused() {
        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, new PodVerificationService.VerifyPodCommand(
                null, null, null, null, null, null, "Ramesh", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        verify(provider, never()).analyze(any());
    }

    // ------------------------------------------------------------------ getLatest

    @Test
    @DisplayName("getLatest 404s when no verification has been run")
    void getLatestNotFound() {
        when(podVerificationRepository.findAllByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.getLatest(SHIPMENT_ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ------------------------------------------------------------------ review

    @Test
    @DisplayName("approving a PENDING result moves it to PASS and stamps the reviewer")
    void approveMovesToPass() {
        PodVerification existing = pendingVerification();
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        PodVerification saved = service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(true, "Looks fine"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
        assertThat(saved.getReviewedBy()).isEqualTo(CALLER);
        assertThat(saved.getReviewedAt()).isNotNull();
        assertThat(saved.getReviewRemarks()).isEqualTo("Looks fine");
        verify(shipmentService).markPodApproved(SHIPMENT_ID);
    }

    @Test
    @DisplayName("rejecting a PENDING result moves it to FAIL")
    void rejectMovesToFail() {
        PodVerification existing = pendingVerification();
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        PodVerification saved = service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(false, "Unclear photo"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.FAIL);
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("reviewing an already-decided verification is refused")
    void reviewIllegalWhenNotPending() {
        PodVerification existing = pendingVerification();
        existing.setVerificationStatus(PodVerificationStatus.PASS);
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(true, null)))
                .isInstanceOf(BusinessRuleException.class);
    }

    // ------------------------------------------------------------------ uploadByCompany

    @Test
    @DisplayName("company upload always resolves to PASS, no AI call, and marks POD approved")
    void companyUploadAlwaysPasses() {
        PodVerification saved = service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
        assertThat(saved.getVerificationScore()).isEqualTo(100);
        assertThat(saved.getAiProvider()).isEqualTo("company-direct");
        verify(provider, never()).analyze(any());
        verify(shipmentService).uploadPodFile(eq(SHIPMENT_ID), any());
        verify(shipmentService).markPodApproved(SHIPMENT_ID);
    }

    @Test
    @DisplayName("company upload works against a DELIVERED shipment too, not just OUT_FOR_DELIVERY")
    void companyUploadAllowsDelivered() {
        Shipment delivered = outForDeliveryShipment();
        delivered.setStatus(ShipmentStatus.DELIVERED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(delivered);

        PodVerification saved = service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
    }

    @Test
    @DisplayName("company upload is refused for a shipment that's neither OUT_FOR_DELIVERY nor DELIVERED")
    void companyUploadRefusedForWrongStatus() {
        Shipment booked = outForDeliveryShipment();
        booked.setStatus(ShipmentStatus.BOOKED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(booked);

        assertThatThrownBy(() -> service.uploadByCompany(SHIPMENT_ID, companyUploadCommand()))
                .isInstanceOf(BusinessRuleException.class);
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("company upload is refused without a photo, before any upload attempt")
    void companyUploadRefusedWithoutPhoto() {
        assertThatThrownBy(() -> service.uploadByCompany(SHIPMENT_ID,
                new PodVerificationService.CompanyUploadPodCommand(
                        null, null, null, null, null, null, "Ramesh",
                        null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        verify(shipmentService, never()).uploadPodFile(any(), any());
    }

    // ------------------------------------------------------------------ helpers

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "user@test.local", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    private static Shipment outForDeliveryShipment() {
        Shipment shipment = new Shipment();
        shipment.setId(SHIPMENT_ID);
        shipment.setShipmentNumber("SHP-000001");
        shipment.setTrackingNumber("TRK-000001");
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        return shipment;
    }

    private static ShipmentAsset asset(String kind) {
        ShipmentAsset asset = ShipmentAsset.builder().shipmentId(SHIPMENT_ID)
                .assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD)
                .kind(kind).assetUrl("https://store/pod/x.jpg").build();
        asset.setId(UUID.randomUUID());
        return asset;
    }

    private static byte[] photoBytes() {
        return new byte[]{1, 2, 3, 4};
    }

    private static PodVerificationService.CompanyUploadPodCommand companyUploadCommand() {
        return new PodVerificationService.CompanyUploadPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null, "Ramesh",
                null, null, null, null, null, null);
    }

    private static PodVerificationService.VerifyPodCommand command(String receiverName) {
        return new PodVerificationService.VerifyPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null,
                receiverName, "TRK-000001", "SHP-000001", null, null);
    }

    private static PodAnalysisResult result(int score, boolean signature, boolean mustReview) {
        return new PodAnalysisResult(score, List.of("scored"), signature, "GOOD",
                "Ramesh", "TRK-000001", null, false, mustReview, false, null);
    }

    private static PodVerification mockExisting() {
        PodVerification v = PodVerification.builder().shipmentId(UUID.randomUUID())
                .verificationStatus(PodVerificationStatus.PASS).verificationScore(90)
                .podHash("abc").aiProvider("heuristic-local").aiModel("structural-v1").build();
        v.setId(UUID.randomUUID());
        return v;
    }

    private static PodVerification pendingVerification() {
        PodVerification v = PodVerification.builder().shipmentId(SHIPMENT_ID)
                .verificationStatus(PodVerificationStatus.PENDING).verificationScore(70)
                .aiProvider("heuristic-local").aiModel("structural-v1").build();
        v.setId(UUID.randomUUID());
        return v;
    }
}
