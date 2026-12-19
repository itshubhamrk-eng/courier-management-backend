package com.courier.modules.ewaybill.api.dto;

import com.courier.modules.ewaybill.domain.EwayBillApiMode;
import com.courier.shared.gst.ValidGstin;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(name = "CompanyEwayBillConfigRequest", description = "A company's E-Way Bill GSP account for one GSTIN")
public record CompanyEwayBillConfigRequest(
        @NotBlank @ValidGstin @Size(max = 15) String gstin,
        @Schema(description = "Use this account for E-Way Bills of this GSTIN. Needs username and password.")
        boolean enabled,
        @NotNull EwayBillApiMode mode,
        @Size(max = 50) @Schema(description = "Which GSP the account is with") String gspProvider,
        @Size(max = 15) @Schema(description = "The company's transporter id (TRANSIN or GSTIN)") String transporterId,
        @Size(max = 100) String apiUsername,
        @Size(max = 200) @Schema(description = "Blank keeps the stored password") String apiPassword,
        @Size(max = 255) String clientId,
        @Size(max = 500) @Schema(description = "Blank keeps the stored secret") String clientSecret,
        @Size(max = 500) String remarks
) {
}
