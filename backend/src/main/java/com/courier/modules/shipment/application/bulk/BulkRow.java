package com.courier.modules.shipment.application.bulk;

import java.util.Map;

/**
 * One data row of a Bulk Booking file.
 *
 * @param rowNo the Excel row number (header row = 1, first data row = 2), kept so errors
 *              can name the row the operator sees in their file
 * @param cells values keyed by {@link BulkColumn#key()}, trimmed; a blank cell is absent
 */
public record BulkRow(int rowNo, Map<String, String> cells) {

    public BulkRow {
        cells = cells == null ? Map.of() : Map.copyOf(cells);
    }

    /** The cell's value, or {@code ""} when blank. */
    public String get(BulkColumn column) {
        return cells.getOrDefault(column.key(), "");
    }
}
