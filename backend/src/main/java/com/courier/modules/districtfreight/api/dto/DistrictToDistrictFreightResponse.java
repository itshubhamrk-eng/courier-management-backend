package com.courier.modules.districtfreight.api.dto;

import com.courier.modules.districtfreight.domain.DistrictFreightLevel;
import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A district-to-district rate row; district and state names are resolved server-side. */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "DistrictToDistrictFreightResponse", description = "District to District Freight rate row, in full")
public record DistrictToDistrictFreightResponse(
        UUID id, UUID companyId,
        UUID fromDistrictId, String fromDistrictName,
        UUID toDistrictId, String toDistrictName,
        UUID toStateId, String toStateName, DistrictFreightLevel level,
        BigDecimal rate1To15, BigDecimal rate16To50, BigDecimal rate51To100,
        BigDecimal rate101To1000, BigDecimal rate1001To1500, BigDecimal rate1501To2000,
        boolean odaApplicable, BigDecimal odaCharge,
        DistrictFreightStatus status,
        UUID createdBy, Instant createdDate, UUID updatedBy, Instant updatedDate, Long version
) {
}
