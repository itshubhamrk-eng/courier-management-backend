package com.courier.modules.customer.api.dto;

import java.math.BigDecimal;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerStatus;
import com.courier.modules.customer.domain.CustomerType;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Full representation of a customer, including its addresses. Nulls are serialised. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "CustomerResponse", description = "Customer in full, with its addresses")
public record CustomerResponse(
        UUID id, UUID companyId, String customerCode, CustomerType customerType,
        String companyName, String firstName, String middleName, String lastName,
        @Schema(description = "Company name for a business, otherwise the person's full name")
        String displayName,
        String mobile, String alternateMobile, String email,
        String gstNumber, String panNumber,
        boolean whatsappEnabled, boolean smsEnabled, boolean emailEnabled,
        String contactPerson, CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
        String billingAddressLine1, String billingAddressLine2, String billingCity,
        String billingState, String billingPincode,
        CustomerStatus status,
        UUID createdBy, Instant createdDate, UUID updatedBy, Instant updatedDate, Long version,
        List<CustomerAddressResponse> addresses,
        @Schema(description = "CFT (kg per cubic foot) for bookings; null = standard volumetric divisor")
        BigDecimal cft,
        @Schema(description = "Parent business customer; null for none") UUID parentCustomerId,
        String parentCustomerName,
        @Schema(description = "How many child customers this customer has") long childCount,
        @Schema(description = "PER_KG or PER_BOX") CustomerRateType rateType,
        @Schema(description = "Minimum chargeable weight (kg); null = company default")
        BigDecimal minChargeableWeightKg
) {
}
