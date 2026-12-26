package com.courier.modules.customerpricing.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

/** Wire contract of {@code /api/v1/customer-box-rates}. */
public final class CustomerBoxRateDtos {

    private CustomerBoxRateDtos() {
    }

    /** {@code districtId} is the To district. {@code version} is used on update only. A zero rate is
     *  refused by the service, with its own message. */
    public record SaveRequest(
            @NotNull UUID customerId,
            @NotNull UUID fromDistrictId,
            @NotNull UUID districtId,
            @NotNull @Digits(integer = 8, fraction = 4) BigDecimal ratePerBox,
            Boolean odaApplicable,
            @DecimalMin("0") @Digits(integer = 8, fraction = 4) BigDecimal odaCharge,
            @PositiveOrZero Long version) {
    }

    /** A null {@code fromDistrictId} is a row saved before From districts existed ("From: not set"). */
    public record BoxRateResponse(
            UUID id, UUID customerId, UUID fromDistrictId, String fromDistrictName,
            UUID districtId, String districtName, String stateName,
            BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge, String status, Long version) {
    }
}
