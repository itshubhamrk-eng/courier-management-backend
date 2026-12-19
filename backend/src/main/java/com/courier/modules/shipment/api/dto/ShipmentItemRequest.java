package com.courier.modules.shipment.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** One packed item on a booking/update request. */
@Schema(name = "ShipmentItemRequest", description = "One packed item")
public record ShipmentItemRequest(
        @NotBlank @Size(max = 150) String itemName,
        @Min(1) Integer quantity,
        @NotNull @DecimalMin(value = "0.001") BigDecimal weight,
        @DecimalMin(value = "0.01") BigDecimal lengthCm,
        @DecimalMin(value = "0.01") BigDecimal widthCm,
        @DecimalMin(value = "0.01") BigDecimal heightCm,
        @DecimalMin(value = "0") BigDecimal declaredValue,
        Boolean fragile,
        Boolean dangerousGoods,
        @Schema(description = "HSN / SAC code, 4, 6 or 8 digits. Required on every item when an E-Way Bill is "
                + "required and no E-Way Bill number is typed.")
        @jakarta.validation.constraints.Pattern(regexp = "^$|^([0-9]{4}|[0-9]{6}|[0-9]{8})$",
                message = "must be 4, 6 or 8 digits") String hsnCode,
        @Schema(description = "GST UQC, e.g. NOS, KGS, BOX") @Size(max = 3) String quantityUnit,
        @DecimalMin(value = "0") BigDecimal taxableValue,
        @DecimalMin(value = "0") @jakarta.validation.constraints.DecimalMax("100") BigDecimal cgstRate,
        @DecimalMin(value = "0") @jakarta.validation.constraints.DecimalMax("100") BigDecimal sgstRate,
        @DecimalMin(value = "0") @jakarta.validation.constraints.DecimalMax("100") BigDecimal igstRate,
        @DecimalMin(value = "0") @jakarta.validation.constraints.DecimalMax("1000") BigDecimal cessRate,
        @Schema(description = "Which of gst.invoices this item is on. May be omitted when there is one invoice.")
        @Size(max = 50) String invoiceNumber
) {
}
