package com.courier.modules.ewaybill.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(name = "EwayBillEventResponse", description = "One call made to the E-Way Bill provider")
public record EwayBillEventResponse(UUID id, String operation, UUID requestId, String providerName, String gstin,
                                    String outcome, String message, String requestPayload, String responsePayload,
                                    Long durationMs, Instant attemptedAt) {
}
