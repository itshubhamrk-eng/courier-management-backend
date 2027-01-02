package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Schema(name = "ShipmentInvoiceResponse", description = "One consignor invoice a shipment carries")
public record ShipmentInvoiceResponse(UUID id, String invoiceNumber, LocalDate invoiceDate,
                                      BigDecimal invoiceValue, String documentType,
                                      String ewayBillNumber) {
}
