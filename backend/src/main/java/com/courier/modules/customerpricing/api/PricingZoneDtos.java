package com.courier.modules.customerpricing.api;

import com.courier.modules.customerpricing.domain.FallbackScope;
import com.courier.modules.customerpricing.domain.ZoneStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Wire contract of {@code /api/v1/pricing-zones}. */
public final class PricingZoneDtos {

    private PricingZoneDtos() {
    }

    public record LocationRequest(@NotNull UUID districtId, UUID cityId) {
    }

    /** Copy the districts/cities of {@code sourceZoneId} (any customer's zone) into the zone in the path. */
    public record CopyLocationsRequest(@NotNull UUID sourceZoneId) {
    }

    /** {@code skipped}: one line per location left out because this customer already covers it. */
    public record CopyLocationsResponse(int added, List<String> skipped, ZoneResponse zone) {
    }

    public record CreateRequest(
            @NotNull UUID customerId,
            @NotBlank @Size(max = 100) String zoneName,
            @Size(max = 255) String description,
            FallbackScope fallbackScope,
            @Valid List<LocationRequest> locations) {
    }

    public record CopyRequest(@NotNull UUID sourceCustomerId,
                              @NotEmpty @Size(max = 50) List<@NotNull UUID> targetCustomerIds) {
    }

    /** One entry per target: the counts when {@code copied}, otherwise the reason it was refused. */
    public record CopyTargetResult(UUID targetCustomerId, boolean copied, int zonesCreated, int locationsCreated,
                                   int ratesCopied, String error) {
    }

    public record CopyResponse(List<CopyTargetResult> results) {
    }

    public record UpdateRequest(
            @NotBlank @Size(max = 100) String zoneName,
            @Size(max = 255) String description,
            @NotNull @PositiveOrZero Long version) {
    }

    public record LocationResponse(UUID id, UUID districtId, String districtName, UUID cityId, String cityName) {
    }

    public record ZoneResponse(
            UUID id, UUID customerId, String customerName, String zoneName, String description,
            FallbackScope fallbackScope, ZoneStatus status, boolean hasRate, List<LocationResponse> locations,
            Instant createdDate, Instant updatedDate, Long version) {
    }
}
