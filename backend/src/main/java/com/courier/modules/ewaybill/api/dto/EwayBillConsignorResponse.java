package com.courier.modules.ewaybill.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(name = "EwayBillConsignorResponse")
public record EwayBillConsignorResponse(UUID id, String gstin, String name, boolean authorised,
                                        LocalDate authorisedOn, String authorisedNote, boolean eInvoiceEnabled,
                                        Instant updatedAt) {
}
