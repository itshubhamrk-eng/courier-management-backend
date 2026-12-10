package com.courier.modules.customer.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "CustomerImportRowResult", description = "Outcome of one location row of a customer Excel import")
public record CustomerImportRowResult(
        @Schema(description = "Sheet name and row number the location was taken from", example = "OUR LOCATION #12")
        String source,
        @Schema(description = "Location / depot code from the sheet", example = "2701") String locationCode,
        @Schema(description = "Customer code it maps to", example = "WELMADE-2701") String customerCode,
        @Schema(description = "Customer name it maps to") String customerName,
        String city,
        String pincode,
        @Schema(description = "WOULD_CREATE (preview), CREATED (import), SKIPPED (code already on file) or ERROR")
        String outcome,
        @Schema(description = "Why it failed or was skipped, or a note; null otherwise") String message
) {
}
