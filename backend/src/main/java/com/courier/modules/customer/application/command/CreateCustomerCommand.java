package com.courier.modules.customer.application.command;

import java.math.BigDecimal;
import java.util.UUID;
import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customer.domain.CustomerPaymentMode;
import com.courier.modules.customer.domain.CustomerRateType;
import com.courier.modules.customer.domain.CustomerType;

/**
 * @param customerCode blank/null means "next in order", e.g. {@code AMBX001}
 */
public record CreateCustomerCommand(
        String customerCode,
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
        /** Null means "default true" — see {@code CustomerServiceImpl.create}. */
        Boolean whatsappEnabled,
        Boolean smsEnabled,
        Boolean emailEnabled,
        String contactPerson,
        CustomerPaymentMode defaultPaymentMode,
        BillingFrequency billingFrequency,
        String billingAddressLine1,
        String billingAddressLine2,
        String billingCity,
        String billingState,
        String billingPincode,
        /** CFT (kg per cubic foot); null keeps the standard volumetric divisor. */
        BigDecimal cft,
        /** Parent business customer; null for none. */
        UUID parentCustomerId,
        /** Null means {@code PER_KG}. */
        CustomerRateType rateType,
        /** Minimum chargeable weight (kg); null keeps the company default. */
        BigDecimal minChargeableWeightKg
) {
    /** The shape before the customer minimum chargeable weight: company default. */
    public CreateCustomerCommand(String customerCode, CustomerType customerType, String companyName,
                                 String firstName, String middleName, String lastName, String mobile,
                                 String alternateMobile, String email, String gstNumber, String panNumber,
                                 Boolean whatsappEnabled, Boolean smsEnabled, Boolean emailEnabled,
                                 String contactPerson, CustomerPaymentMode defaultPaymentMode,
                                 BillingFrequency billingFrequency, String billingAddressLine1,
                                 String billingAddressLine2, String billingCity, String billingState,
                                 String billingPincode, BigDecimal cft, UUID parentCustomerId,
                                 CustomerRateType rateType) {
        this(customerCode, customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile,
                email, gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson,
                defaultPaymentMode, billingFrequency, billingAddressLine1, billingAddressLine2, billingCity,
                billingState, billingPincode, cft, parentCustomerId, rateType, null);
    }

    /** The shape before the rate type: per kg. */
    public CreateCustomerCommand(String customerCode, CustomerType customerType, String companyName,
                                 String firstName, String middleName, String lastName, String mobile,
                                 String alternateMobile, String email, String gstNumber, String panNumber,
                                 Boolean whatsappEnabled, Boolean smsEnabled, Boolean emailEnabled,
                                 String contactPerson, CustomerPaymentMode defaultPaymentMode,
                                 BillingFrequency billingFrequency, String billingAddressLine1,
                                 String billingAddressLine2, String billingCity, String billingState,
                                 String billingPincode, BigDecimal cft, UUID parentCustomerId) {
        this(customerCode, customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile,
                email, gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson,
                defaultPaymentMode, billingFrequency, billingAddressLine1, billingAddressLine2, billingCity,
                billingState, billingPincode, cft, parentCustomerId, (CustomerRateType) null);
    }

    /** The shape before CFT: no customer CFT. */
    public CreateCustomerCommand(String customerCode, CustomerType customerType, String companyName,
                                 String firstName, String middleName, String lastName, String mobile,
                                 String alternateMobile, String email, String gstNumber, String panNumber,
                                 Boolean whatsappEnabled, Boolean smsEnabled, Boolean emailEnabled,
                                 String contactPerson, CustomerPaymentMode defaultPaymentMode,
                                 BillingFrequency billingFrequency, String billingAddressLine1,
                                 String billingAddressLine2, String billingCity, String billingState,
                                 String billingPincode) {
        this(customerCode, customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile,
                email, gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson,
                defaultPaymentMode, billingFrequency, billingAddressLine1, billingAddressLine2, billingCity,
                billingState, billingPincode, null, null);
    }

    /** The shape before the parent link: no parent. */
    public CreateCustomerCommand(String customerCode, CustomerType customerType, String companyName,
                                 String firstName, String middleName, String lastName, String mobile,
                                 String alternateMobile, String email, String gstNumber, String panNumber,
                                 Boolean whatsappEnabled, Boolean smsEnabled, Boolean emailEnabled,
                                 String contactPerson, CustomerPaymentMode defaultPaymentMode,
                                 BillingFrequency billingFrequency, String billingAddressLine1,
                                 String billingAddressLine2, String billingCity, String billingState,
                                 String billingPincode, BigDecimal cft) {
        this(customerCode, customerType, companyName, firstName, middleName, lastName, mobile, alternateMobile,
                email, gstNumber, panNumber, whatsappEnabled, smsEnabled, emailEnabled, contactPerson,
                defaultPaymentMode, billingFrequency, billingAddressLine1, billingAddressLine2, billingCity,
                billingState, billingPincode, cft, null);
    }
}
