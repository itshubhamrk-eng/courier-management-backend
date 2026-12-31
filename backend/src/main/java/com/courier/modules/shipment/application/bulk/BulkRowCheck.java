package com.courier.modules.shipment.application.bulk;

import java.math.BigDecimal;
import java.util.List;

/**
 * A row's check: its problems, or what it would cost.
 *
 * @param freight   the preview's freight; null when the row has errors
 * @param netAmount the preview's net amount; null when the row has errors
 */
public record BulkRowCheck(int rowNo, List<BulkCellError> errors, BigDecimal freight, BigDecimal netAmount,
                           boolean ewayBillRequired) {

    /** This check with its freight and net amount taken out (a TBB row seen by a non-admin). */
    public BulkRowCheck withChargesHidden() {
        return new BulkRowCheck(rowNo, errors, null, null, ewayBillRequired);
    }
}
