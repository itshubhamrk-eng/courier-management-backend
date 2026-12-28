package com.courier.modules.districtfreight.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.util.UUID;

/** Wire contract of {@code /api/v1/cp-box-rates}. */
public final class CpBoxRateDtos {

    private CpBoxRateDtos() {
    }

    /** {@code districtId} is the destination district. {@code version} is used on update only. A zero
     *  rate is refused by the service, with its own message. */
    public record SaveRequest(
            @NotNull UUID branchId,
            @NotNull UUID districtId,
            @NotNull @Digits(integer = 8, fraction = 4) BigDecimal ratePerBox,
            Boolean odaApplicable,
            @DecimalMin("0") @Digits(integer = 8, fraction = 4) BigDecimal odaCharge,
            @PositiveOrZero Long version) {
    }

    public record BoxRateResponse(
            UUID id, UUID branchId, UUID districtId, String districtName, String stateName,
            BigDecimal ratePerBox, boolean odaApplicable, BigDecimal odaCharge, String status, Long version) {
    }
}
