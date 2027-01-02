package com.courier.modules.shipment.application.bulk;

import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.ShipmentService.ShipmentPreview;
import com.courier.modules.shipment.domain.BookedAt;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.shared.exception.ApiException;
import com.courier.shared.exception.BusinessRuleException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Checks and books the rows of a Bulk Booking file.
 *
 * <p>Deliberately <b>not</b> {@code @Transactional}: each row is booked by its own
 * {@link ShipmentService#create} call, so each commits (and, for cash, charges the branch
 * wallet) on its own, and one failing row never rolls back the rows booked before it.
 * Every check is the single-booking one — {@link ShipmentService#preview} — so a bulk
 * row is never booked when a single booking would be refused.
 */
@Service
public class BulkBookingService {

    /** Rows per {@link #book} call: keeps one HTTP request short and lets the screen show progress. */
    public static final int MAX_BOOK_ROWS = 50;

    private static final String CAN_BULK_BOOK = "@ticks.can('quick-booking', 'CREATE')";

    private final BulkRowMapper mapper;
    private final ShipmentService shipments;

    public BulkBookingService(BulkRowMapper mapper, ShipmentService shipments) {
        this.mapper = mapper;
        this.shipments = shipments;
    }

    /** Owner's rule 2026-12-31: a TBB row's freight is shown to Company Admin only. Null in
     *  hand-built unit tests, which then hide nothing. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.courier.modules.master.application.TbbChargeVisibility tbbVisibility;

    @PreAuthorize(CAN_BULK_BOOK)
    public List<BulkRowCheck> validate(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt,
                                       List<BulkRow> rows) {
        return validate(mode, branchId, customerId, bookedAt, null, rows);
    }

    /** @param onBehalfOfBranchId a hub's "Book on behalf of" branch for every row; null for none */
    @PreAuthorize(CAN_BULK_BOOK)
    public List<BulkRowCheck> validate(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt,
                                       UUID onBehalfOfBranchId, List<BulkRow> rows) {
        BulkRowMapper.BulkContext ctx = mapper.context(mode, branchId, customerId, bookedAt, onBehalfOfBranchId);
        Map<Integer, BulkCellError> duplicates = duplicateShipmentNumbers(rows);
        java.util.function.Predicate<UUID> hidden = tbbVisibility == null ? id -> false : tbbVisibility.hiddenModes();
        return rows.stream().map(row -> {
            Checked checked = check(row, ctx, duplicates.get(row.rowNo()));
            boolean tbb = checked.mapped() != null && checked.mapped().command() != null
                    && hidden.test(checked.mapped().command().paymentModeId());
            return tbb ? checked.check().withChargesHidden() : checked.check();
        }).toList();
    }

    @PreAuthorize(CAN_BULK_BOOK)
    public List<BulkRowResult> book(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt,
                                    List<BulkRow> rows) {
        return book(mode, branchId, customerId, bookedAt, null, rows);
    }

    /** @param onBehalfOfBranchId a hub's "Book on behalf of" branch for every row; null for none */
    @PreAuthorize(CAN_BULK_BOOK)
    public List<BulkRowResult> book(BulkMode mode, UUID branchId, UUID customerId, BookedAt bookedAt,
                                    UUID onBehalfOfBranchId, List<BulkRow> rows) {
        if (rows.size() > MAX_BOOK_ROWS) {
            throw new BusinessRuleException("Book at most " + MAX_BOOK_ROWS + " rows at a time.");
        }
        BulkRowMapper.BulkContext ctx = mapper.context(mode, branchId, customerId, bookedAt, onBehalfOfBranchId);
        Map<Integer, BulkCellError> duplicates = duplicateShipmentNumbers(rows);
        List<BulkRowResult> results = new ArrayList<>();
        for (BulkRow row : rows) {
            Checked checked = check(row, ctx, duplicates.get(row.rowNo()));
            if (!checked.check().errors().isEmpty()) {
                results.add(BulkRowResult.failed(row.rowNo(), checked.check().errors().get(0).message()));
                continue;
            }
            try {
                Shipment shipment = shipments.create(checked.mapped().command());
                results.add(BulkRowResult.booked(row.rowNo(), shipment.getId(), shipment.getShipmentNumber()));
            } catch (AccessDeniedException e) {
                throw e;
            } catch (RuntimeException e) {
                String message = e.getMessage() == null || e.getMessage().isBlank() ? "Booking failed." : e.getMessage();
                results.add(BulkRowResult.failed(row.rowNo(), message));
            }
        }
        return results;
    }

    /** The row's check, and the command (with E-Way Bill data when needed) to book it with. */
    private record Checked(BulkRowCheck check, BulkRowMapper.Mapped mapped) {
    }

    private Checked check(BulkRow row, BulkRowMapper.BulkContext ctx, BulkCellError duplicate) {
        List<BulkCellError> errors = new ArrayList<>();
        if (duplicate != null) {
            errors.add(duplicate);
        }
        BulkRowMapper.Mapped mapped = mapper.map(row, ctx, false);
        if (!mapped.errors().isEmpty()) {
            errors.addAll(mapped.errors());
            return new Checked(new BulkRowCheck(row.rowNo(), errors, null, null, false), mapped);
        }
        ShipmentPreview preview;
        try {
            preview = shipments.preview(mapped.command());
        } catch (ApiException e) {
            errors.add(new BulkCellError(columnFor(e.getMessage(), ctx.mode()), e.getMessage()));
            return new Checked(new BulkRowCheck(row.rowNo(), errors, null, null, false), mapped);
        }
        if (preview.ewayBillRequired()) {
            mapped = mapper.map(row, ctx, true);
            errors.addAll(mapped.errors());
        }
        if (!errors.isEmpty()) {
            return new Checked(new BulkRowCheck(row.rowNo(), errors, null, null, preview.ewayBillRequired()), mapped);
        }
        ShipmentCharge charge = preview.charges() == null ? null : preview.charges().charge();
        return new Checked(new BulkRowCheck(row.rowNo(), List.of(),
                charge == null ? null : charge.getFreight(),
                charge == null ? null : charge.getNetAmount(),
                preview.ewayBillRequired()), mapped);
    }

    /** Rows sharing a Shipment No (case ignored), each with the error naming all of them. */
    private static Map<Integer, BulkCellError> duplicateShipmentNumbers(List<BulkRow> rows) {
        Map<String, List<BulkRow>> byNumber = new LinkedHashMap<>();
        for (BulkRow row : rows) {
            String number = row.get(BulkColumn.SHIPMENT_NO);
            if (!number.isEmpty()) {
                byNumber.computeIfAbsent(number.toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(row);
            }
        }
        Map<Integer, BulkCellError> errors = new LinkedHashMap<>();
        byNumber.values().stream().filter(list -> list.size() > 1).forEach(list -> {
            List<String> numbers = list.stream().map(r -> String.valueOf(r.rowNo())).toList();
            String joined = String.join(", ", numbers.subList(0, numbers.size() - 1))
                    + " and " + numbers.get(numbers.size() - 1);
            BulkCellError error = new BulkCellError(BulkColumn.SHIPMENT_NO.key(),
                    "Shipment No " + list.get(0).get(BulkColumn.SHIPMENT_NO) + " is used on rows " + joined + ".");
            list.forEach(r -> errors.put(r.rowNo(), error));
        });
        return errors;
    }

    /** The column a booking refusal is about, read from its message; null when it is about the row. */
    static String columnFor(String message, BulkMode mode) {
        if (message == null) {
            return null;
        }
        String m = message.toLowerCase(Locale.ROOT);
        if (m.contains("delivery pincode") || m.contains("destination")) {
            return BulkColumn.RECEIVER_PINCODE.key();
        }
        if (m.contains("pickup pincode")) {
            return mode == BulkMode.CASH ? BulkColumn.SENDER_PINCODE.key() : null;
        }
        if (m.contains("gstin")) {
            if (m.contains("consignor") || m.contains("sender")) {
                return BulkColumn.SENDER_GSTIN.key();
            }
            if (m.contains("consignee") || m.contains("receiver")) {
                return BulkColumn.RECEIVER_GSTIN.key();
            }
        }
        if (m.contains("e-way")) {
            return BulkColumn.EWAY_BILL_NO.key();
        }
        if (m.contains("shipment number")) {
            return BulkColumn.SHIPMENT_NO.key();
        }
        if (m.contains("weight")) {
            return BulkColumn.WEIGHT_KG.key();
        }
        if (m.contains("service")) {
            return BulkColumn.SERVICE_TYPE.key();
        }
        return null;
    }
}
