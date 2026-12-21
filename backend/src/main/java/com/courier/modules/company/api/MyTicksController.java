package com.courier.modules.company.api;

import com.courier.modules.company.application.SwitchedMenus;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.SecurityUtils;
import com.courier.shared.security.TickAction;
import com.courier.shared.security.TickLookupPort;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What the signed-in user's screens read to show or hide menus and buttons. */
@RestController
@RequestMapping("/api/v1/me/ticks")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "User Permissions", description = "A user's menu permissions, on top of their role's defaults")
public class MyTicksController {

    private final TickLookupPort ticks;
    private final SwitchedMenus switchedMenus;
    private final com.courier.modules.company.application.BranchReach branchReach;

    /**
     * @param admin         an admin: every box on every unlocked menu
     * @param switchedMenus menu codes decided by ticks; any other menu follows the older rules
     * @param ticks         per switched menu, the actions the caller may do; a menu with none is absent
     * @param allBranches   the caller reaches every branch of the company (an admin, or no branch
     *                      of their own) and picks one where a page needs one
     */
    public record MyTicksResponse(boolean admin, List<String> switchedMenus, Map<String, List<String>> ticks,
                                  boolean allBranches) { }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "The caller's permission ticks")
    public ApiResponse<MyTicksResponse> mine() {
        AuthenticatedUser user = SecurityUtils.requireCurrentUser();
        EffectiveTicks effective = ticks.ticksOf(user.userId(), user.companyId(), user.roles());

        Map<String, List<String>> byMenu = new LinkedHashMap<>();
        for (String menu : switchedMenus.all()) {
            List<String> actions = new ArrayList<>();
            for (TickAction action : TickAction.values()) {
                if (effective.can(menu, action)) {
                    actions.add(action.name());
                }
            }
            if (!actions.isEmpty()) {
                byMenu.put(menu, actions);
            }
        }
        boolean admin = effective.platform() || effective.admin();
        boolean allBranches = admin || !branchReach.hasOwnBranch(user.userId(), user.companyId());
        return ApiResponse.success(new MyTicksResponse(admin, List.copyOf(switchedMenus.all()), byMenu, allBranches));
    }
}
