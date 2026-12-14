package com.courier.modules.company.api;

import com.courier.modules.company.application.TickSwitchReportReader;
import com.courier.modules.company.application.TickSwitchReportReader.Row;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The owner's list of permission boxes that were not applied when a module moved to ticks. */
@RestController
@RequestMapping("/api/v1/tick-switch-report")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "User Permissions", description = "A user's menu permissions, on top of their role's defaults")
public class TickSwitchReportController {

    private final TickSwitchReportReader reader;

    @GetMapping
    @PreAuthorize("hasRole('" + Roles.COMPANY_ADMIN + "')")
    @Operation(summary = "Boxes that were not applied at switch-over",
            description = "Permission boxes that had no real effect before their module moved to "
                    + "permission ticks. Access was kept as it really was; review these by hand.")
    public ApiResponse<List<Row>> list() {
        return ApiResponse.success(reader.rowsOf(SecurityUtils.requireCurrentUser().companyId()));
    }
}
