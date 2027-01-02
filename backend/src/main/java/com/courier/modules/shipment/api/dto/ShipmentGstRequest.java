package com.courier.modules.shipment.api.dto;

import com.courier.shared.gst.ValidGstin;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * GST data for E-Way Bills, sent with a booking or an edit. Omit it entirely on an edit to
 * keep what the shipment already has.
 */
@Schema(name = "ShipmentGstRequest", description = "Consignor invoices and both parties' GST identity")
public record ShipmentGstRequest(
        @Valid @Size(max = 20)
        @Schema(description = "One entry per consignor invoice. Empty uses the E-Way Bill block's invoice, if any.")
        List<Invoice> invoices,
        @Valid Party consignor,
        @Valid Party consignee
) {

    @Schema(name = "ShipmentInvoiceRequest")
    public record Invoice(
            @NotBlank @Size(max = 50) String invoiceNumber,
            LocalDate invoiceDate,
            @DecimalMin(value = "0") BigDecimal invoiceValue,
            @Schema(description = "INVOICE (default) | BILL_OF_SUPPLY | DELIVERY_CHALLAN | BILL_OF_ENTRY | CREDIT_NOTE | OTHERS")
            String documentType,
            @Size(max = 20)
            @Schema(description = "This invoice's E-Way Bill No, 12 or 14 digits. Required when the invoice value "
                    + "is over the company's E-Way Bill limit; optional below it. Omitted on an edit keeps the stored one.")
            String ewayBillNumber
    ) {
    }

    @Schema(name = "ShipmentPartyGstRequest")
    public record Party(
            @ValidGstin(allowUnregistered = true)
            @Schema(description = "15-character GSTIN, checksum verified. Blank or URP = unregistered.")
            @Size(max = 15) String gstin,
            @Size(max = 150) String tradeName,
            @Size(max = 100) String place
    ) {
    }
}
