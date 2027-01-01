package com.courier.modules.customer.application.command;

import java.math.BigDecimal;
import java.util.UUID;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerType;

/** Full replacement of the editable fields. A blank {@code customerCode} keeps the current code. */
public record UpdateCustomerCommand(
        CustomerType customerType,
        String companyName,
        String firstName,
        String middleName,
        String lastName,
        String mobile,
        String alternateMobile,
        String email,
        String gstNumber,
        String panNumber,
        boolean whatsappEnabled,
        boolean smsEnabled,
        boolean emailEnabled,
        String contactPerson,
        CustomerPaymentMode defaultPaymentMode,
        BillingFrequency billingFrequency,
        String billingAddressLine1,
        String billingAddressLine2,
        String billingCity,
        String billingState,
        String billingPincode,
        Long expectedVersion,
        String customerCode,
        /** CFT (kg per cubic foot); null keeps the standard volumetric divisor. */
        BigDecimal cft,
        /** Parent business customer; null clears the link. */
        UUID parentCustomerId,
        /** Null keeps the current rate type. */
        CustomerRateType rateType,
        /** Minimum chargeable weight (kg); null means the company default (clears it). */
        BigDecimal minChargeableWeightKg
) {
    /** The shape before the customer minimum chargeable weight: clears it. */
    public UpdateCustomerCommand(CustomerType customerType, String companyName, String firstName,
                                 String middleName, String lastName, String mobile, String alternateMobile,
                                 String email, String gstNumber, String panNumber, boolean whatsappEnabled,
                                 boolean smsEnabled, boolean emailEnabled, String contactPerson,
                                 CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
                                 String billingAddressLine1, String billingAddressLine2, String billingCity,
                                 String billingState, String billingPincode, Long expectedVersion,
                                 String customerCode, BigDecimal cft, UUID parentCustomerId,
                                 CustomerRateType rateType) {
        this(customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile, email,
                gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson, defaultPaymentMode,
                billingFrequency, billingAddressLine1, billingAddressLine2, billingCity, billingState,
                billingPincode, expectedVersion, customerCode, cft, parentCustomerId, rateType, null);
    }

    /** The shape before the rate type: keeps the current one. */
    public UpdateCustomerCommand(CustomerType customerType, String companyName, String firstName,
                                 String middleName, String lastName, String mobile, String alternateMobile,
                                 String email, String gstNumber, String panNumber, boolean whatsappEnabled,
                                 boolean smsEnabled, boolean emailEnabled, String contactPerson,
                                 CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
                                 String billingAddressLine1, String billingAddressLine2, String billingCity,
                                 String billingState, String billingPincode, Long expectedVersion,
                                 String customerCode, BigDecimal cft, UUID parentCustomerId) {
        this(customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile, email,
                gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson, defaultPaymentMode,
                billingFrequency, billingAddressLine1, billingAddressLine2, billingCity, billingState,
                billingPincode, expectedVersion, customerCode, cft, parentCustomerId, (CustomerRateType) null);
    }

    /** The shape before CFT: clears the customer CFT. */
    public UpdateCustomerCommand(CustomerType customerType, String companyName, String firstName,
                                 String middleName, String lastName, String mobile, String alternateMobile,
                                 String email, String gstNumber, String panNumber, boolean whatsappEnabled,
                                 boolean smsEnabled, boolean emailEnabled, String contactPerson,
                                 CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
                                 String billingAddressLine1, String billingAddressLine2, String billingCity,
                                 String billingState, String billingPincode, Long expectedVersion,
                                 String customerCode) {
        this(customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile, email,
                gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson, defaultPaymentMode,
                billingFrequency, billingAddressLine1, billingAddressLine2, billingCity, billingState,
                billingPincode, expectedVersion, customerCode, null, null);
    }

    /** The shape before the parent link: clears the parent. */
    public UpdateCustomerCommand(CustomerType customerType, String companyName, String firstName,
                                 String middleName, String lastName, String mobile, String alternateMobile,
                                 String email, String gstNumber, String panNumber, boolean whatsappEnabled,
                                 boolean smsEnabled, boolean emailEnabled, String contactPerson,
                                 CustomerPaymentMode defaultPaymentMode, BillingFrequency billingFrequency,
                                 String billingAddressLine1, String billingAddressLine2, String billingCity,
                                 String billingState, String billingPincode, Long expectedVersion,
                                 String customerCode, BigDecimal cft) {
        this(customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile, email,
                gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson, defaultPaymentMode,
                billingFrequency, billingAddressLine1, billingAddressLine2, billingCity, billingState,
                billingPincode, expectedVersion, customerCode, cft, null);
    }
}
