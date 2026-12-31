package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.BookingSummaryResponse;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.master.application.TbbChargeVisibility;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BookingSummaryTbbMaskingTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID BRANCH = UUID.randomUUID();
    private static final UUID TBB = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 30);

    private final ShipmentRepository shipments = mock(ShipmentRepository.class);
    private final ShipmentChargeRepository charges = mock(ShipmentChargeRepository.class);
    private final WalletService wallets = mock(WalletService.class);
    private final PaymentModeRepository modes = mock(PaymentModeRepository.class);
    private final BookingSummaryServiceImpl service = new BookingSummaryServiceImpl(shipments, charges,
            mock(ShipmentStatusHistoryRepository.class), wallets);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "tbbVisibility", new TbbChargeVisibility(modes));
        CompanyContext.setCompanyId(COMPANY);
        when(modes.findTbbModeIds(COMPANY)).thenReturn(List.of(TBB));
        when(wallets.getForBranch(null)).thenReturn(Wallet.builder().branchId(BRANCH).build());
        ShipmentRepository.DailyBookingRow row = mock(ShipmentRepository.DailyBookingRow.class);
        when(row.getDay()).thenReturn(DAY);
        when(row.getBookings()).thenReturn(3L);
        when(row.getWeight()).thenReturn(BigDecimal.TEN);
        when(shipments.dailyBookingSummaryByBranch(eq(COMPANY), eq(BRANCH), any(), any())).thenReturn(List.of(row));
        when(charges.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetween(eq(COMPANY), eq(BRANCH), any(), any()))
                .thenReturn(List.of(revenue("900")));
        when(charges.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetweenAndPaymentModeIdIn(
                eq(COMPANY), eq(BRANCH), any(), any(), eq(Set.of(TBB)))).thenReturn(List.of(revenue("600")));
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a branch user's daily booking amount leaves TBB money out; Company Admin's does not")
    void amountsLeaveTbbOut() {
        signedIn(Roles.BRANCH_MANAGER);
        BookingSummaryResponse r = service.summary(DAY, DAY);
        assertThat(r.amount()).isEqualByComparingTo("300");
        assertThat(r.days().get(0).amount()).isEqualByComparingTo("300");

        signedIn(Roles.COMPANY_ADMIN);
        assertThat(service.summary(DAY, DAY).amount()).isEqualByComparingTo("900");
    }

    private static ShipmentChargeRepository.DailyRevenueRow revenue(String amount) {
        return new ShipmentChargeRepository.DailyRevenueRow() {
            @Override public LocalDate getDay() { return DAY; }
            @Override public BigDecimal getRevenue() { return new BigDecimal(amount); }
        };
    }

    private static void signedIn(String role) {
        AuthenticatedUser u = new AuthenticatedUser(UUID.randomUUID(), COMPANY, "u@acme.test", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, null, u.authorities()));
    }
}
