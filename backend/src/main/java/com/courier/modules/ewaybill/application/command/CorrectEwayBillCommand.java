package com.courier.modules.ewaybill.application.command;

import com.courier.modules.ewaybill.application.EwayBillService.GoodsLine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Corrected Part-A data of a bill that has no number yet. Replaces what the bill holds. */
public record CorrectEwayBillCommand(Long expectedVersion, String documentType, String documentNumber,
                                     LocalDate documentDate, BigDecimal invoiceValue, Integer distance,
                                     Party consignor, Party consignee, List<GoodsLine> lines) {

    /** @param gstin blank or {@code URP} for an unregistered party */
    public record Party(String gstin, String name, String address, String place, String pincode, String stateCode) {
    }
}
