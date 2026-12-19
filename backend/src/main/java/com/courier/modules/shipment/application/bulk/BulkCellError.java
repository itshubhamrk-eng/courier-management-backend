package com.courier.modules.shipment.application.bulk;

/**
 * One problem with a Bulk Booking row.
 *
 * @param column the {@link BulkColumn#key()} the problem is in, or null when it concerns
 *               the row as a whole
 */
public record BulkCellError(String column, String message) {
}
