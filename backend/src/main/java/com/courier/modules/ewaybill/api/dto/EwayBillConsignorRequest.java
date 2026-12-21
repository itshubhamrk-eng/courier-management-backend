package com.courier.modules.ewaybill.api.dto;

import com.courier.shared.gst.ValidGstin;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

@Schema(name = "EwayBillConsignorRequest", description = "A customer and whether E-Way Bills may be made for them")
public record EwayBillConsignorRequest(
        @NotBlank @ValidGstin @Size(max = 15) String gstin,
        @NotBlank @Size(max = 150) String name,
        @Schema(description = "The customer authorised us in writing. Needs `authorisedOn`.") boolean authorised,
        LocalDate authorisedOn,
        @Size(max = 500) String authorisedNote,
        @Schema(description = "The customer issues e-invoices, so tax-invoice bills must come from those")
        boolean eInvoiceEnabled
) {
}
