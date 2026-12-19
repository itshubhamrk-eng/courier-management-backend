package com.courier.modules.shipment.api.dto;

import com.courier.modules.shipment.application.bulk.BulkMode;
import com.courier.modules.shipment.application.bulk.BulkRow;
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
     */
    public record BulkBookingRequest(@NotNull BulkMode mode, @NotNull UUID branchId, UUID customerId,
                                     @NotNull @Size(max = 500) List<@Valid BulkRowDto> rows) {

        public List<BulkRow> toRows() {
            return rows.stream().map(BulkRowDto::toRow).toList();
        }
    }

    public record BulkParseResponse(List<BulkRowDto> rows, List<String> fileErrors) {
    }
}
