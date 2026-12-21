package com.courier.modules.ewaybill.api.dto;

import com.courier.modules.ewaybill.domain.EwayBillApiMode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/** Never carries the password or client secret, only whether each is set. */
@Schema(name = "CompanyEwayBillConfigResponse")
public record CompanyEwayBillConfigResponse(
        UUID id,
        String gstin,
        boolean enabled,
        EwayBillApiMode mode,
        String gspProvider,
        String transporterId,
        String apiUsername,
        @Schema(description = "Whether a password is saved, never the password") boolean apiPasswordConfigured,
        String clientId,
        @Schema(description = "Whether a client secret is saved, never the secret") boolean clientSecretConfigured,
        String remarks,
        @Schema(description = "Set when the GSP refused this account's login. No calls are made until it is saved again")
        Instant blockedAt,
        String blockedReason,
        Instant updatedAt,
        Long version
) {
}
