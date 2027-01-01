package com.courier.modules.customer.api.dto;

import java.math.BigDecimal;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code PUT /api/v1/customers/{id}}. Full replacement of the editable fields.
 * {@code customerCode} blank keeps the current code; {@code status} has its own endpoints.
 * {@code version} is required.
 */
@Schema(name = "UpdateCustomerRequest", description = "Full replacement of a customer's editable fields")
public record UpdateCustomerRequest(

        @NotNull CustomerType customerType,
        @Size(max = 150) String companyName,

        @NotBlank @Size(max = 100) String firstName,
        @Size(max = 100) String middleName,
        @NotBlank @Size(max = 100) String lastName,

        @NotBlank
        @Pattern(regexp = "^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String mobile,
        @Pattern(regexp = "^$|^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String alternateMobile,

        @Email @Size(max = 255) String email,

        @Pattern(regexp = "^$|^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$",
                message = "must be a valid 15-character GSTIN")
        String gstNumber,

        @Pattern(regexp = "^$|^[A-Z]{5}[0-9]{4}[A-Z]$", message = "must be a valid 10-character PAN")
        String panNumber,

        boolean whatsappEnabled,
        boolean smsEnabled,
        boolean emailEnabled,
        @Size(max = 150) String contactPerson,
        @Schema(description = "Defaults to PAID when omitted") CustomerPaymentMode defaultPaymentMode,
        @Schema(description = "Defaults to MONTHLY when omitted") BillingFrequency billingFrequency,
        @Size(max = 255) String billingAddressLine1,
        @Size(max = 255) String billingAddressLine2,
        @Size(max = 100) String billingCity,
        @Size(max = 100) String billingState,
        @Pattern(regexp = "^$|^[0-9]{6}$", message = "must be a 6-digit pincode") String billingPincode,

        @NotNull @PositiveOrZero
        @Schema(description = "Version last read; a stale value returns 409") Long version,

        @Size(max = 50)
        @Pattern(regexp = "^$|^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$",
                message = "3-50 chars of letters, digits, space, hyphen or underscore")
        @Schema(description = "New customer code; blank keeps the current one", example = "WELMADE-2701")
        String customerCode,
        @Schema(description = "CFT (kg per cubic foot) for this TBB customer's bookings: volumetric weight = "
                + "cubic feet x CFT. Omit to use the standard volumetric divisor.")
        @jakarta.validation.constraints.DecimalMin(value = "0", inclusive = false) @jakarta.validation.constraints.DecimalMax("100")
        BigDecimal cft,
        @Schema(description = "Parent business customer (a head office over this depot); null for none, "
                + "and on update null removes the link")
        java.util.UUID parentCustomerId,
        @Schema(description = "PER_KG or PER_BOX. Omit to keep the current one.")
        com.courier.modules.customer.domain.CustomerRateType rateType,
        @Schema(description = "Minimum chargeable weight (kg) for this business customer's bookings; replaces "
                + "the company default when set, lower or higher. Omit for the company default.")
        @jakarta.validation.constraints.DecimalMin(value = "0", message = "Minimum chargeable weight cannot be negative")
        @jakarta.validation.constraints.Digits(integer = 7, fraction = 3,
                message = "Minimum chargeable weight: up to 7 digits and 3 decimals")
        BigDecimal minChargeableWeightKg
) {
}
