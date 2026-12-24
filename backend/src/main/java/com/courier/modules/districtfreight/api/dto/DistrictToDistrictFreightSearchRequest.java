package com.courier.modules.districtfreight.api.dto;

import com.courier.modules.districtfreight.domain.DistrictFreightStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Set;
import java.util.UUID;

/** Query parameters of {@code GET /api/v1/district-to-district-freight}. All optional, combined with AND. */
@Schema(name = "DistrictToDistrictFreightSearchRequest", description = "District to District Freight search filters")
public record DistrictToDistrictFreightSearchRequest(
        Set<UUID> fromDistrictId,
        Set<UUID> toDistrictId,
        Set<UUID> toStateId,
        Set<DistrictFreightStatus> status,
        @Schema(description = "Text in the From district, To district or To state name") String q
) {
    public static DistrictToDistrictFreightSearchRequest empty() {
        return new DistrictToDistrictFreightSearchRequest(null, null, null, null, null);
    }
}
