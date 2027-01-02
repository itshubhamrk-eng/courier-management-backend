package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.application.bulk.BulkMode;
import com.courier.modules.shipment.application.bulk.BulkRow;
import com.courier.modules.shipment.domain.BookedAt;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request and response bodies of Bulk Booking ({@code /api/v1/shipments/bulk}). */
public final class BulkBookingDtos {

    private BulkBookingDtos() {
    }

    /** One table row: its Excel row number and its cells keyed by column key. */
    public record BulkRowDto(int rowNo, Map<String, String> cells) {

        public BulkRow toRow() {
            return new BulkRow(rowNo, cells);
        }

        public static BulkRowDto of(BulkRow row) {
            return new BulkRowDto(row.rowNo(), row.cells());
        }
    }

    /**
     * The rows to check or book.
     *
     * @param customerId the TBB customer; required in TBB mode, ignored for cash
     * @param bookedAt   where every row is booked; null means HUB. CUSTOMER only for a hub branch
     */
    /**
     * @param onBehalfOfBranchId hub "Book on behalf of": every row is booked by the hub {@code branchId}
     *                           for this branch (its wallet, rates and commission). Optional.
     */
    public record BulkBookingRequest(@NotNull BulkMode mode, @NotNull UUID branchId, UUID customerId,
                                     @NotNull @Size(max = 500) List<@Valid BulkRowDto> rows, BookedAt bookedAt,
                                     UUID onBehalfOfBranchId) {

        /** Shape before {@code onBehalfOfBranchId}: booked for the hub/branch itself. */
        public BulkBookingRequest(BulkMode mode, UUID branchId, UUID customerId, List<BulkRowDto> rows,
                                  BookedAt bookedAt) {
            this(mode, branchId, customerId, rows, bookedAt, null);
        }

        /** Shape before {@code bookedAt}: every row booked at the hub. */
        public BulkBookingRequest(BulkMode mode, UUID branchId, UUID customerId, List<BulkRowDto> rows) {
            this(mode, branchId, customerId, rows, null, null);
        }


        public List<BulkRow> toRows() {
            return rows.stream().map(BulkRowDto::toRow).toList();
        }
    }

    public record BulkParseResponse(List<BulkRowDto> rows, List<String> fileErrors) {
    }
}
