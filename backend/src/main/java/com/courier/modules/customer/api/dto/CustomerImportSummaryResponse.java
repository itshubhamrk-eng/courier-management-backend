package com.courier.modules.customer.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(name = "CustomerImportSummaryResponse", description = "Row-level summary of a customer Excel import")
public record CustomerImportSummaryResponse(
        boolean dryRun,
        @Schema(description = "Distinct locations found across all sheets") int totalLocations,
        int succeeded,
        int skipped,
        int failed,
        List<CustomerImportRowResult> rows
) {
}
