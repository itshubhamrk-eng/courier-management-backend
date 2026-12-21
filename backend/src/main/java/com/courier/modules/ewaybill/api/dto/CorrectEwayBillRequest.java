package com.courier.modules.ewaybill.api.dto;

import com.courier.shared.gst.QuantityUnit;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Body of {@code PUT /api/v1/eway-bills/{id}/part-a}. */
@Schema(name = "CorrectEwayBillRequest", description = "Corrected Part-A data; saved, checked and sent again")
public record CorrectEwayBillRequest(
        @NotNull Long version,
        @NotBlank String documentType,
        @NotBlank @Size(max = 50) String documentNumber,
        @NotNull LocalDate documentDate,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal invoiceValue,
        @Min(0) Integer distance,
        @NotNull @Valid Party consignor,
        @NotNull @Valid Party consignee,
        @NotEmpty @Size(max = 250) List<@Valid @NotNull Line> lines
) {
    @Schema(name = "CorrectEwayBillParty")
    public record Party(
            @Size(max = 15) String gstin,
            @NotBlank @Size(max = 150) String name,
            @Size(max = 500) String address,
            @Size(max = 100) String place,
            @Size(max = 10) String pincode,
            @Pattern(regexp = "^$|^[0-9]{2}$", message = "must be the 2-digit GST state code") String stateCode) {
    }

    @Schema(name = "CorrectEwayBillLine")
    public record Line(
            @NotBlank @Size(max = 150) String productName,
            @Size(max = 8) String hsnCode,
            @DecimalMin("0") BigDecimal quantity,
            QuantityUnit quantityUnit,
            @DecimalMin("0") BigDecimal taxableValue,
            @DecimalMin("0") @DecimalMax("100") BigDecimal cgstRate,
            @DecimalMin("0") @DecimalMax("100") BigDecimal sgstRate,
            @DecimalMin("0") @DecimalMax("100") BigDecimal igstRate,
            @DecimalMin("0") @DecimalMax("999") BigDecimal cessRate) {
    }
}
