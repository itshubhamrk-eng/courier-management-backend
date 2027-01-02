package com.courier.modules.manifest.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "CancelDispatchedManifestRequest")
public record CancelDispatchedManifestRequest(
        @Schema(description = "Why it is taken back; kept in the history") @NotBlank @Size(max = 255) String reason) {
}
