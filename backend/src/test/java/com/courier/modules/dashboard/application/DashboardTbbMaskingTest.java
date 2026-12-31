package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.DashboardSummaryResponse;
import com.courier.modules.dashboard.domain.DashboardBranchDirectoryPort;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.finance.domain.WalletRepository;
import com.courier.modules.finance.domain.WalletTransactionRepository;
import com.courier.modules.manifest.domain.ManifestRepository;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.pod.application.PodVerificationService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Owner's rule 2026-12-31: the dashboard shows a branch user no TBB money — not per row, not in a total. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DashboardTbbMaskingTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final UUID PAID = UUID.randomUUID();

    @Mock private ShipmentRepository shipmentRepository;
    @Mock private ShipmentChargeRepository chargeRepository;
    @Mock private ShipmentStatusHistoryRepository historyRepository;
    @Mock private WalletTransactionRepository walletTransactionRepository;
    @Mock private WalletService walletService;
    @Mock private ManifestRepository manifestRepository;
    @Mock private WalletRepository walletRepository;
    @Mock private DashboardBranchDirectoryPort branchDirectory;
    @Mock private PodVerificationService podVerificationService;
    @Mock private PaymentModeRepository paymentModeRepository;

    private DashboardServiceImpl service;
    private Shipment tbb;
    private Shipment paid;

    @BeforeEach
    void setUp() {
        service = new DashboardServiceImpl(shipmentRepository, chargeRepository, historyRepository,
                walletTransactionRepository, walletService, manifestRepository, walletRepository, branchDirectory,
                podVerificationService, paymentModeRepository);
        ReflectionTestUtils.setField(service, "tbbVisibility", new TbbChargeVisibility(paymentModeRepository));
        CompanyContext.setCompanyId(COMPANY);
        when(paymentModeRepository.findTbbModeIds(COMPANY)).thenReturn(List.of(TBB));
        when(walletService.getForBranch(null)).thenReturn(Wallet.builder().branchId(BRANCH).build());

        tbb = Shipment.builder().paymentModeId(TBB).trackingNumber("T1").status(ShipmentStatus.BOOKED).build();
        tbb.setId(UUID.randomUUID());
        paid = Shipment.builder().paymentModeId(PAID).trackingNumber("T2").status(ShipmentStatus.BOOKED).build();
        paid.setId(UUID.randomUUID());
        ReflectionTestUtils.setField(tbb, "createdAt", java.time.Instant.now().minusSeconds(60));
        ReflectionTestUtils.setField(paid, "createdAt", java.time.Instant.now());
        when(shipmentRepository.findTop5ByCompanyIdAndBookingBranchIdOrderByCreatedAtDesc(COMPANY, BRANCH))
                .thenReturn(List.of(tbb, paid));
        when(chargeRepository.findByShipmentIdIn(anyCollection())).thenReturn(List.of(
                ShipmentCharge.builder().shipmentId(tbb.getId()).netAmount(new BigDecimal("30")).build(),
                ShipmentCharge.builder().shipmentId(paid.getId()).netAmount(new BigDecimal("47")).build()));
        when(chargeRepository.sumNetAmountByCompanyIdAndBookingBranchIdAndBookingDateBetween(
                eq(COMPANY), eq(BRANCH), any(LocalDate.class), any(LocalDate.class))).thenReturn(new BigDecimal("77"));
        when(chargeRepository.sumNetAmountByCompanyIdAndBookingBranchIdAndBookingDateBetweenAndPaymentModeIdIn(
                eq(COMPANY), eq(BRANCH), any(LocalDate.class), any(LocalDate.class), eq(Set.of(TBB))))
                .thenReturn(new BigDecimal("30"));
        LocalDate today = LocalDate.now();
        when(chargeRepository.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetween(
                eq(COMPANY), eq(BRANCH), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(List.of(revenue(today, "77")));
        when(chargeRepository.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetweenAndPaymentModeIdIn(
                eq(COMPANY), eq(BRANCH), any(LocalDate.class), any(LocalDate.class), eq(Set.of(TBB))))
                .thenReturn(List.of(revenue(today, "30")));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a branch manager's collection, revenue chart and recent rows leave TBB money out")
    void branchManagerSeesNoTbbMoney() {
        signedIn(Roles.BRANCH_MANAGER);

        DashboardSummaryResponse r = service.summary();

        assertThat(r.statistics().todayCollection()).isEqualByComparingTo("47");
        assertThat(r.statistics().totalRevenue()).isEqualByComparingTo("47");
        assertThat(lastRevenuePoint(r)).isEqualByComparingTo("47");
        assertThat(r.recentShipments().get(0).amount()).isNull();
        assertThat(r.recentShipments().get(1).amount()).isEqualByComparingTo("47");
        assertThat(r.recentActivity()).filteredOn(a -> "BOOKING".equals(a.kind()))
                .extracting(a -> a.amount() == null ? null : a.amount().toPlainString())
                .containsExactlyInAnyOrder(null, "47");
    }

    @Test
    @DisplayName("Company Admin's dashboard is unchanged")
    void adminUnchanged() {
        signedIn(Roles.COMPANY_ADMIN);

        DashboardSummaryResponse r = service.summary();

        assertThat(r.statistics().todayCollection()).isEqualByComparingTo("77");
        assertThat(r.recentShipments().get(0).amount()).isEqualByComparingTo("30");
    }

    private static BigDecimal lastRevenuePoint(DashboardSummaryResponse r) {
        var points = r.charts().revenueTrend().get(0).points();
        return points.get(points.size() - 1).value();
    }

    private static ShipmentChargeRepository.DailyRevenueRow revenue(LocalDate day, String amount) {
        return new ShipmentChargeRepository.DailyRevenueRow() {
            @Override public LocalDate getDay() { return day; }
            @Override public BigDecimal getRevenue() { return new BigDecimal(amount); }
        };
    }

    private static void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@acme.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }
}
