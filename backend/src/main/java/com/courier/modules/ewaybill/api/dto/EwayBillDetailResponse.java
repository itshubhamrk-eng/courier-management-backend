package com.courier.modules.ewaybill.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Everything a person needs to see and correct a bill's Part-A. Nulls are serialised. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "EwayBillDetailResponse", description = "A bill's Part-A data, goods lines and what is wrong with them")
public record EwayBillDetailResponse(
        UUID id, UUID shipmentId, Long version,
        String status, String ewayBillNumber, String lastError, String lastAttemptOutcome,
        String documentType, String documentNumber, LocalDate documentDate,
        BigDecimal invoiceValue, Integer distance,
        BigDecimal taxableValue, BigDecimal cgstAmount, BigDecimal sgstAmount, BigDecimal igstAmount,
        BigDecimal cessAmount,
        Party consignor, Party consignee, List<Line> lines,
        List<Problem> errors, List<Problem> warnings
) {
    @Schema(name = "EwayBillDetailParty")
    public record Party(String gstin, String name, String address, String place, String pincode, String stateCode) {
    }

    @Schema(name = "EwayBillDetailLine")
    public record Line(String productName, String hsnCode, BigDecimal quantity, String quantityUnit,
                       BigDecimal taxableValue, BigDecimal cgstRate, BigDecimal sgstRate, BigDecimal igstRate,
                       BigDecimal cessRate) {
    }

    @Schema(name = "EwayBillProblem", description = "`field` is a request field, e.g. `consigneePincode` or `lines[0].hsnCode`")
    public record Problem(String field, String message) {
    }
}
