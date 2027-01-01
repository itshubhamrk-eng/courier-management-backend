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
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/customers}. {@code COMPANY_ADMIN}, {@code BRANCH_MANAGER}
 * or an operator booking at the counter.
 *
 * <p>Not accepted: {@code companyId} (from the JWT), {@code status} (a new customer
 * starts ACTIVE). {@code customerCode} is optional — blank generates one. GST is
 * mandatory only when {@code customerType} is {@code BUSINESS}, enforced server-side
 * because it depends on another field.
 */
@Schema(name = "CreateCustomerRequest", description = "New customer within the caller's company")
public record CreateCustomerRequest(

        @Size(max = 50)
        @Pattern(regexp = "^$|^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$",
                message = "3-50 chars of letters, digits, space, hyphen or underscore")
        @Schema(description = "Blank gives the next number in order", example = "AMBX001") String customerCode,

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
        @Schema(description = "Mandatory when customerType is BUSINESS", example = "27ABCDE1234F1Z5")
        String gstNumber,

        @Pattern(regexp = "^$|^[A-Z]{5}[0-9]{4}[A-Z]$", message = "must be a valid 10-character PAN")
        String panNumber,

        @Schema(description = "Communication preference — defaults to true when omitted") Boolean whatsappEnabled,
        @Schema(description = "Communication preference — defaults to true when omitted") Boolean smsEnabled,
        @Schema(description = "Communication preference — defaults to true when omitted") Boolean emailEnabled,
        @Size(max = 150) String contactPerson,
        @Schema(description = "Defaults to PAID when omitted") CustomerPaymentMode defaultPaymentMode,
        @Schema(description = "Defaults to MONTHLY when omitted") BillingFrequency billingFrequency,
        @Size(max = 255) String billingAddressLine1,
        @Size(max = 255) String billingAddressLine2,
        @Size(max = 100) String billingCity,
        @Size(max = 100) String billingState,
        @Pattern(regexp = "^$|^[0-9]{6}$", message = "must be a 6-digit pincode") String billingPincode,
        @Schema(description = "CFT (kg per cubic foot) for this TBB customer's bookings: volumetric weight = "
                + "cubic feet x CFT. Omit to use the standard volumetric divisor.")
        @jakarta.validation.constraints.DecimalMin(value = "0", inclusive = false) @jakarta.validation.constraints.DecimalMax("100")
        BigDecimal cft,
        @Schema(description = "Parent business customer (a head office over this depot); null for none, "
                + "and on update null removes the link")
        java.util.UUID parentCustomerId,
        @Schema(description = "PER_KG or PER_BOX. Omit to price per kg.")
        com.courier.modules.customer.domain.CustomerRateType rateType,
        @Schema(description = "Minimum chargeable weight (kg) for this business customer's bookings; replaces "
                + "the company default when set, lower or higher. Omit for the company default.")
        @jakarta.validation.constraints.DecimalMin(value = "0", message = "Minimum chargeable weight cannot be negative")
        @jakarta.validation.constraints.Digits(integer = 7, fraction = 3,
                message = "Minimum chargeable weight: up to 7 digits and 3 decimals")
        BigDecimal minChargeableWeightKg
) {
}
