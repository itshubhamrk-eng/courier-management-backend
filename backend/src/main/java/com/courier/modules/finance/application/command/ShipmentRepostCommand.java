package com.courier.modules.finance.application.command;

import com.courier.modules.finance.domain.SubTransactionType;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Moves a shipment's wallet entries by the given differences after an edit. {@code category}
 * is the entry kind (SBK, TPY, COD, COM, DRS, DWC, ODA); {@code delta} is how much more
 * (positive) or less (negative) of it the shipment now carries; {@code branchId} is where to
 * post it when the shipment has no such entry yet (otherwise the entry's own wallet is used).
 */
public record ShipmentRepostCommand(String shipmentNumber, List<Line> lines, String remarks) {

    public record Line(SubTransactionType category, UUID branchId, BigDecimal delta) {
    }
}
