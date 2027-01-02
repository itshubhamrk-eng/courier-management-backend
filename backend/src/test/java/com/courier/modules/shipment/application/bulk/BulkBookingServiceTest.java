package com.courier.modules.shipment.application.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.ShipmentCharges;
import com.courier.modules.shipment.application.ShipmentService.ShipmentPreview;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.shared.exception.BusinessRuleException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class BulkBookingServiceTest {

    private static final UUID BRANCH = UUID.randomUUID();

    private final ShipmentService shipments = mock(ShipmentService.class);
    private final BulkRowMapper mapper = mock(BulkRowMapper.class);
    private final BulkBookingService service = new BulkBookingService(mapper, shipments);
    private final BulkRowMapper.BulkContext ctx = new BulkRowMapper.BulkContext(BulkMode.CASH, BRANCH, null);

    @BeforeEach
    void setUp() {
        when(mapper.context(BulkMode.CASH, BRANCH, null, null, null)).thenReturn(ctx);
        when(mapper.map(any(), eq(ctx), anyBoolean())).thenAnswer(inv -> {
            BulkRow row = inv.getArgument(0);
            if (row.cells().containsKey("bad")) {
                return new BulkRowMapper.Mapped(null, List.of(new BulkCellError("pieces", "Pieces is required.")));
            }
            boolean eway = inv.getArgument(2);
            if (eway && !row.cells().containsKey("ewayBillNo")) {
                return new BulkRowMapper.Mapped(null, List.of(new BulkCellError("ewayBillNo", "E-Way Bill needed.")));
            }
            return new BulkRowMapper.Mapped(command(row.rowNo()), List.of());
        });
        when(shipments.preview(any())).thenReturn(preview(false));
    }

    /** A command whose remarks carry the row number, so stubs can tell rows apart. */
    private static CreateShipmentCommand command(int rowNo) {
        CreateShipmentCommand c = mock(CreateShipmentCommand.class);
        when(c.remarks()).thenReturn("row" + rowNo);
        when(c.manualShipmentNumber()).thenReturn(null);
        return c;
    }

    private static ShipmentPreview preview(boolean ewayRequired) {
        ShipmentCharge charge = new ShipmentCharge();
        charge.setFreight(new BigDecimal("120"));
        charge.setNetAmount(new BigDecimal("141.60"));
        return new ShipmentPreview(null, null, null, null, null, null, ewayRequired, null, null,
                new ShipmentCharges(charge, null, null, List.of()));
    }

    private static BulkRow row(int rowNo, String... keyValues) {
        Map<String, String> cells = new java.util.HashMap<>();
        cells.put("receiverName", "R" + rowNo);
        for (int i = 0; i < keyValues.length; i += 2) {
            cells.put(keyValues[i], keyValues[i + 1]);
        }
        return new BulkRow(rowNo, cells);
    }

    private static Shipment booked(String number) {
        Shipment s = new Shipment();
        s.setId(UUID.randomUUID());
        s.setShipmentNumber(number);
        return s;
    }

    @Test
    @org.junit.jupiter.api.DisplayName("an invoice over the E-Way Bill limit with no number shows on the E-Way Bill No column")
    void invoiceEwayNumberErrorOnItsColumn() {
        String message = "Invoice INV-001 is ₹62,000: enter its E-Way Bill No (12 or 14 digits).";
        when(shipments.preview(any())).thenThrow(new BusinessRuleException(message));

        BulkRowCheck check = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2))).get(0);

        assertThat(check.errors()).containsExactly(new BulkCellError("ewayBillNo", message));
        assertThat(BulkBookingService.columnFor("Invoice A1: an E-Way Bill No is 12 or 14 digits.", BulkMode.TBB))
                .isEqualTo("ewayBillNo");
    }

    @Test
    void validateReturnsFreightForGoodRow() {
        List<BulkRowCheck> checks = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2)));

        assertThat(checks).hasSize(1);
        assertThat(checks.get(0).rowNo()).isEqualTo(2);
        assertThat(checks.get(0).errors()).isEmpty();
        assertThat(checks.get(0).freight()).isEqualByComparingTo("120");
        assertThat(checks.get(0).netAmount()).isEqualByComparingTo("141.60");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a non-admin checking TBB rows sees no freight; the rows still check and book")
    void tbbRowsHideMoneyFromNonAdmin() {
        UUID tbb = UUID.randomUUID();
        when(mapper.map(any(), eq(ctx), anyBoolean())).thenAnswer(inv -> {
            CreateShipmentCommand c = command(((BulkRow) inv.getArgument(0)).rowNo());
            when(c.paymentModeId()).thenReturn(tbb);
            return new BulkRowMapper.Mapped(c, List.of());
        });
        var repo = mock(com.courier.modules.master.domain.PaymentModeRepository.class);
        when(repo.findTbbModeIds(any())).thenReturn(List.of(tbb));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "tbbVisibility",
                new com.courier.modules.master.application.TbbChargeVisibility(repo));
        var user = new com.courier.shared.security.AuthenticatedUser(UUID.randomUUID(), UUID.randomUUID(),
                "op@acme.test", java.util.Set.of(com.courier.shared.security.Roles.OPERATOR), "jti");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        user, null, user.authorities()));
        try {
            BulkRowCheck check = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2))).get(0);

            assertThat(check.errors()).isEmpty();
            assertThat(check.freight()).isNull();
            assertThat(check.netAmount()).isNull();
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void previewRefusalMapsToColumn() {
        when(shipments.preview(any())).thenThrow(new BusinessRuleException("Delivery pincode 999999 is not serviceable."));

        BulkRowCheck check = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2))).get(0);

        assertThat(check.errors()).containsExactly(
                new BulkCellError("receiverPincode", "Delivery pincode 999999 is not serviceable."));
        assertThat(check.freight()).isNull();
    }

    @Test
    void ewayRequiredAddsEwayCheck() {
        when(shipments.preview(any())).thenReturn(preview(true));

        BulkRowCheck check = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2))).get(0);

        assertThat(check.ewayBillRequired()).isTrue();
        assertThat(check.errors()).extracting(BulkCellError::column).containsExactly("ewayBillNo");
    }

    @Test
    void duplicateShipmentNoFlagsBothRows() {
        List<BulkRowCheck> checks = service.validate(BulkMode.CASH, BRANCH, null, null,
                List.of(row(2, "shipmentNo", "SN1"), row(3), row(5, "shipmentNo", "sn1")));

        BulkCellError expected = new BulkCellError("shipmentNo", "Shipment No SN1 is used on rows 2 and 5.");
        assertThat(checks.get(0).errors()).contains(expected);
        assertThat(checks.get(1).errors()).isEmpty();
        assertThat(checks.get(2).errors()).contains(expected);
    }

    @Test
    void bookContinuesAfterAFailedRow() {
        when(shipments.create(any())).thenAnswer(inv -> {
            CreateShipmentCommand c = inv.getArgument(0);
            if (c.remarks().equals("row3")) {
                throw new BusinessRuleException("Insufficient wallet balance.");
            }
            return booked("SHP-" + c.remarks());
        });

        List<BulkRowResult> results = service.book(BulkMode.CASH, BRANCH, null, null, List.of(row(2), row(3), row(4)));

        assertThat(results).extracting(BulkRowResult::rowNo).containsExactly(2, 3, 4);
        assertThat(results.get(0).shipmentNumber()).isEqualTo("SHP-row2");
        assertThat(results.get(1).error()).isEqualTo("Insufficient wallet balance.");
        assertThat(results.get(1).shipmentId()).isNull();
        assertThat(results.get(2).shipmentNumber()).isEqualTo("SHP-row4");
        verify(shipments, times(3)).create(any());
    }

    @Test
    void bookSkipsRowsThatFailValidation() {
        when(shipments.create(any())).thenReturn(booked("SHP1"));

        List<BulkRowResult> results = service.book(BulkMode.CASH, BRANCH, null, null, List.of(row(2, "bad", "x"), row(3)));

        assertThat(results.get(0).error()).isEqualTo("Pieces is required.");
        assertThat(results.get(1).shipmentNumber()).isEqualTo("SHP1");
        verify(shipments, times(1)).create(any());
    }

    @Test
    void bookRefusesMoreThan50Rows() {
        List<BulkRow> rows = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            rows.add(row(i + 2));
        }

        assertThatThrownBy(() -> service.book(BulkMode.CASH, BRANCH, null, null, rows))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Book at most 50 rows at a time.");
        verify(shipments, never()).create(any());
    }

    @Test
    void serviceIsNotTransactional() {
        assertThat(BulkBookingService.class.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(Arrays.stream(BulkBookingService.class.getDeclaredMethods())
                .noneMatch(m -> m.isAnnotationPresent(Transactional.class))).isTrue();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Booked at from the upload reaches the row context on validate and book")
    void bookedAtIsPassedToContext() {
        BulkRowMapper.BulkContext atCustomer = new BulkRowMapper.BulkContext(BulkMode.CASH, BRANCH, null, BookedAt.CUSTOMER);
        when(mapper.context(BulkMode.CASH, BRANCH, null, BookedAt.CUSTOMER, null)).thenReturn(atCustomer);
        when(mapper.map(any(), eq(atCustomer), anyBoolean())).thenAnswer(inv ->
                new BulkRowMapper.Mapped(command(((BulkRow) inv.getArgument(0)).rowNo()), List.of()));
        when(shipments.create(any())).thenReturn(booked("SHP1"));

        service.validate(BulkMode.CASH, BRANCH, null, BookedAt.CUSTOMER, List.of(row(2)));
        service.book(BulkMode.CASH, BRANCH, null, BookedAt.CUSTOMER, List.of(row(2)));

        verify(mapper, times(2)).context(BulkMode.CASH, BRANCH, null, BookedAt.CUSTOMER, null);
        verify(mapper, times(2)).map(any(), eq(atCustomer), anyBoolean());
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Book on behalf of from the upload reaches the row context on validate and book")
    void onBehalfIsPassedToContext() {
        UUID cp = UUID.randomUUID();
        BulkRowMapper.BulkContext forCp = new BulkRowMapper.BulkContext(BulkMode.CASH, BRANCH, null, null, cp);
        when(mapper.context(BulkMode.CASH, BRANCH, null, null, cp)).thenReturn(forCp);
        when(mapper.map(any(), eq(forCp), anyBoolean())).thenAnswer(inv ->
                new BulkRowMapper.Mapped(command(((BulkRow) inv.getArgument(0)).rowNo()), List.of()));
        when(shipments.create(any())).thenReturn(booked("KOTH-000001"));

        service.validate(BulkMode.CASH, BRANCH, null, null, cp, List.of(row(2)));
        List<BulkRowResult> results = service.book(BulkMode.CASH, BRANCH, null, null, cp, List.of(row(2)));

        verify(mapper, times(2)).context(BulkMode.CASH, BRANCH, null, null, cp);
        assertThat(results).hasSize(1);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("a non-hub branch booking at customer: preview refuses, the row shows why")
    void customerAtNonHubShowsRowError() {
        when(shipments.preview(any())).thenThrow(new BusinessRuleException("Booked at Customer is only for hub bookings."));

        BulkRowCheck check = service.validate(BulkMode.CASH, BRANCH, null, null, List.of(row(2))).get(0);

        assertThat(check.errors()).extracting(BulkCellError::message)
                .containsExactly("Booked at Customer is only for hub bookings.");
        assertThat(check.errors().get(0).column()).isNull();
    }
}
