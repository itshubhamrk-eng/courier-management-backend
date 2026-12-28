package com.courier.modules.company.api.dto;

import com.courier.modules.company.domain.BranchRateLevel;
import com.courier.modules.company.domain.BranchRateType;
import com.courier.modules.company.domain.BranchType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.UUID;

/**
 * Body of {@code PUT /api/v1/branches/{id}}. Full replacement of the editable fields.
 * {@code status} and {@code managerId} have their own endpoints. {@code version} is
 * required.
 */
@Schema(name = "UpdateBranchRequest", description = "Full replacement of a branch's editable fields")
public record UpdateBranchRequest(

        @NotBlank @Size(max = 50)
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$",
                message = "3-50 chars of letters, digits, space, hyphen or underscore")
        @Schema(example = "PUNE_MAIN") String branchCode,

        @NotBlank @Size(max = 150) String branchName,
        @NotNull BranchType branchType,

        @Email @Size(max = 255) String email,
        @Pattern(regexp = "^$|^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String mobile,
        @Pattern(regexp = "^$|^[+]?[0-9 \\-]{7,20}$", message = "must be a valid phone number")
        String alternateMobile,

        @Size(max = 255) String addressLine1,
        @Size(max = 255) String addressLine2,
        @Size(max = 100) String country,
        @Size(max = 100) String state,
        @Size(max = 100) String city,
        @Size(max = 100) String district,
        @Size(max = 100) String taluka,
        @Size(max = 20) String postalCode,

        @DecimalMin("-90.0") @DecimalMax("90.0") @Digits(integer = 3, fraction = 6) BigDecimal latitude,
        @DecimalMin("-180.0") @DecimalMax("180.0") @Digits(integer = 3, fraction = 6) BigDecimal longitude,

        LocalTime openingTime,
        LocalTime closingTime,
        @Size(max = 40) String workingDays,

        Boolean allowBooking, Boolean allowDelivery, Boolean allowPickup,
        Boolean allowManifest, Boolean allowCashCollection, Boolean allowWallet,
        @Schema(description = "Credit branch commission to the wallet the instant a PREPAID "
                + "booking debit settles.")
        Boolean instantCommission,

        @Size(max = 500) String remarks,

        @Pattern(regexp = "^$|^[0-9]{2}[A-Za-z]{5}[0-9]{4}[A-Za-z][1-9A-Za-z]Z[0-9A-Za-z]$",
                message = "must be a valid 15-character GSTIN")
        @Schema(description = "Branch's GSTIN. Optional.", example = "27AAAAA0000A1Z5") String gstNumber,
        @Pattern(regexp = "^$|^[A-Za-z]{5}[0-9]{4}[A-Za-z]$", message = "must be a valid 10-character PAN")
        @Schema(description = "Branch's PAN. Optional.", example = "AAAAA0000A") String panNumber,

        @NotNull @DecimalMin("0.0") @DecimalMax("100.0")
        @Schema(description = "GST percentage", example = "18") BigDecimal gstPercentage,
        @NotNull @DecimalMin("0.0") @DecimalMax("100.0")
        @Schema(description = "Company's commission percentage on other charges", example = "20") BigDecimal commissionOnOtherCharges,
        @NotNull @DecimalMin("0.0") @DecimalMax("100.0")
        @Schema(description = "Commission percentage on basic freight", example = "10") BigDecimal commissionOnBasicFreight,
        @NotNull @DecimalMin("0.0") @DecimalMax("100.0")
        @Schema(description = "Company service charge percentage", example = "10") BigDecimal companyServiceChargePercentage,
        @NotNull @DecimalMin("0.0")
        @Schema(description = "DRS charge per item quantity, debited on delivery "
                + "(drsCharge = drsChargePerQty * qty)", example = "2") BigDecimal drsChargePerQty,
        @NotNull @DecimalMin("0.0")
        @Schema(description = "Delivery commission per kg, credited on delivery "
                + "(deliveryCommission = rate * max(actual weight, deliveryCommissionMinWeightKg))",
                example = "1.5") BigDecimal deliveryCommissionRatePerKg,
        @NotNull @DecimalMin("0.0")
        @Schema(description = "Minimum weight (kg) for delivery commission", example = "10")
        BigDecimal deliveryCommissionMinWeightKg,
        @NotNull @DecimalMin("0.0")
        @Schema(description = "ODA charge credited to this branch's wallet per delivered shipment that "
                + "carries an ODA charge", example = "50")
        BigDecimal odaChargeAmount,

        @Schema(description = "Whose rates a CP branch books at. DISTRICT needs a home district; only a company admin may change it. Omit to keep the current value.")
        BranchRateLevel rateLevel,
        @Schema(description = "District master id. Only a company admin may change it. Omit to keep the current value.")
        UUID homeDistrictId,
        @Schema(description = "PER_BOX prices a CP branch per box. Only a company admin may change it. Omit to keep the current value.")
        BranchRateType rateType,

        @NotNull @PositiveOrZero
        @Schema(description = "Version last read; a stale value returns 409") Long version
) {
}
