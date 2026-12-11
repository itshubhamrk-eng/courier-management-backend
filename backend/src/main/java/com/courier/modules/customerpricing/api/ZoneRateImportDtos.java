package com.courier.modules.customerpricing.api;

import java.util.List;

/** Wire contract of the zone + rate Excel import ({@code /api/v1/pricing-zones/import}). */
public final class ZoneRateImportDtos {

    private ZoneRateImportDtos() {
    }

    /**
     * @param source  sheet name and row number
     * @param outcome WOULD_CREATE / WOULD_UPDATE (preview), CREATED / UPDATED (import) or ERROR
     * @param message what was (or would be) done, or why the row failed
     */
    public record RowResult(String source, String customerCode, String zoneName, String outcome, String message) {
    }

    public record Summary(boolean dryRun, int totalRows, int succeeded, int failed, List<RowResult> rows) {
    }
}
