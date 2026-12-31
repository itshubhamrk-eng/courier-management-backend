package com.courier.modules.dashboard.application;

import com.courier.modules.dashboard.api.dto.BookingSummaryResponse;
import com.courier.modules.dashboard.api.dto.BookingSummaryResponse.Day;
import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.Wallet;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentChargeRepository.DailyRevenueRow;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.modules.shipment.domain.ShipmentStatusHistoryRepository;
import com.courier.modules.shipment.domain.ShipmentRepository.DailyBookingRow;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BookingSummaryServiceImpl implements BookingSummaryService {

    private static final long MAX_RANGE_DAYS = 366;

    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository shipmentChargeRepository;
    private final ShipmentStatusHistoryRepository statusHistoryRepository;
    private final WalletService walletService;

    /** Owner's rule 2026-12-31: TBB money is Company Admin's alone. Optional for hand-built tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    /** Deliberately not {@code @Transactional}: {@link #ownBranchId} calls the wallet service's own
     *  transactional proxy, which may throw for a caller with no branch (see DashboardServiceImpl). */
    @Override
    public BookingSummaryResponse summary(LocalDate from, LocalDate to) {
        LocalDate end = to != null ? to : LocalDate.now();
        LocalDate start = from != null ? from : end.withDayOfMonth(1);
        if (start.isAfter(end)) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED, "'from' must not be after 'to'.");
        }
        if (start.plusDays(MAX_RANGE_DAYS).isBefore(end)) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "Date range cannot exceed " + MAX_RANGE_DAYS + " days.");
        }
        UUID companyId = CompanyContext.requireCompanyId();
        UUID branchId = ownBranchId();

        List<DailyBookingRow> rows = branchId == null
                ? shipmentRepository.dailyBookingSummaryByCompany(companyId, start, end)
                : shipmentRepository.dailyBookingSummaryByBranch(companyId, branchId, start, end);
        List<DailyRevenueRow> revenue = branchId == null
                ? shipmentChargeRepository.dailyRevenueByCompanyIdAndBookingDateBetween(companyId, start, end)
                : shipmentChargeRepository.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetween(
                        companyId, branchId, start, end);
        Map<LocalDate, BigDecimal> amountByDay = new HashMap<>();
        revenue.forEach(r -> amountByDay.put(r.getDay(), r.getRevenue()));
        if (tbbVisibility != null && !tbbVisibility.callerSeesTbbCharges()) {
            java.util.Set<UUID> tbb = tbbVisibility.tbbModeIds();
            if (!tbb.isEmpty()) {
                List<DailyRevenueRow> tbbRevenue = branchId == null
                        ? shipmentChargeRepository.dailyRevenueByCompanyIdAndBookingDateBetweenAndPaymentModeIdIn(
                                companyId, start, end, tbb)
                        : shipmentChargeRepository.dailyRevenueByCompanyIdAndBookingBranchIdAndBookingDateBetweenAndPaymentModeIdIn(
                                companyId, branchId, start, end, tbb);
                tbbRevenue.forEach(r -> amountByDay.computeIfPresent(r.getDay(),
                        (d, v) -> v.subtract(r.getRevenue() == null ? BigDecimal.ZERO : r.getRevenue())));
            }
        }

        Instant fromInstant = start.atStartOfDay(BUSINESS_ZONE).toInstant();
        Instant toInstant = end.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant();
        long deliveredInPeriod = branchId == null
                ? statusHistoryRepository.countEnteredStatusBetween(
                        companyId, ShipmentStatus.DELIVERED, fromInstant, toInstant)
                : statusHistoryRepository.countEnteredStatusAtBranchBetween(
                        companyId, branchId, ShipmentStatus.DELIVERED, fromInstant, toInstant);

        List<Day> days = rows.stream()
                .map(r -> new Day(r.getDay(), r.getBookings(), r.getQty(), r.getWeight(),
                        amountByDay.getOrDefault(r.getDay(), BigDecimal.ZERO), r.getDelivered(),
                        r.getBookings() - r.getDelivered()))
                .toList();
        return new BookingSummaryResponse(start, end,
                days.stream().mapToLong(Day::bookings).sum(),
                days.stream().mapToLong(Day::qty).sum(),
                days.stream().map(Day::weight).reduce(BigDecimal.ZERO, BigDecimal::add),
                days.stream().map(Day::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                days.stream().mapToLong(Day::delivered).sum(), deliveredInPeriod, days);
    }

    /** The caller's own branch, or null for a company-level caller. */
    private UUID ownBranchId() {
        try {
            Wallet wallet = walletService.getForBranch(null);
            return wallet == null ? null : wallet.getBranchId();
        } catch (BusinessRuleException e) {
            return null;
        }
    }
}
