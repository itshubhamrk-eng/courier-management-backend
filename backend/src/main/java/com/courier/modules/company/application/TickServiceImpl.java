package com.courier.modules.company.application;

import com.courier.modules.company.domain.CompanyMenuLock;
import com.courier.modules.company.domain.CompanyMenuLockRepository;
import com.courier.modules.company.domain.MenuItem;
import com.courier.modules.company.domain.MenuItemRepository;
import com.courier.modules.company.domain.RoleMenu;
import com.courier.modules.company.domain.RoleMenuRepository;
import com.courier.modules.company.domain.UserMenuGrant;
import com.courier.modules.company.domain.UserMenuGrantRepository;
import com.courier.modules.company.domain.UserRole;
import com.courier.modules.company.domain.UserRoleRepository;
import com.courier.shared.security.EffectiveTicks;
import com.courier.shared.security.Roles;
import com.courier.shared.security.TickAction;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Computes a user's effective ticks.
 *
 * <p>Per menu and action: the user's own box when the admin set it, otherwise ticked when any
 * of the user's roles ticks it. Admins need no rows. A menu locked for the company, or under
 * a locked group, is locked for everyone in the company.
 */
@Service
@RequiredArgsConstructor
public class TickServiceImpl implements TickService {

    private final UserRoleRepository userRoleRepository;
    private final RoleMenuRepository roleMenuRepository;
    private final UserMenuGrantRepository userMenuGrantRepository;
    private final CompanyMenuLockRepository companyMenuLockRepository;
    private final MenuItemRepository menuItemRepository;

    @Override
    @Transactional(readOnly = true)
    public EffectiveTicks ticksOf(UUID userId, UUID companyId, Set<String> roles) {
        boolean platform = roles.contains(Roles.SUPER_ADMIN) || roles.contains(Roles.PLATFORM_ADMIN);
        if (platform) {
            return new EffectiveTicks(true, true, Map.of(), Set.of());
        }
        List<MenuItem> menus = menuItemRepository.findAll();
        Set<String> locked = lockedCodes(companyId, menus);
        if (roles.contains(Roles.COMPANY_ADMIN)) {
            return new EffectiveTicks(false, true, Map.of(), locked);
        }
        return new EffectiveTicks(false, false, tickedByMenu(userId, menus), locked);
    }

    @Override
    public void evictUser(UUID userId) {
        // No cache yet.
    }

    @Override
    public void evictCompany(UUID companyId) {
        // No cache yet.
    }

    private Map<String, Set<TickAction>> tickedByMenu(UUID userId, List<MenuItem> menus) {
        Map<UUID, String> codeById = menus.stream().collect(Collectors.toMap(MenuItem::getId, MenuItem::getCode));

        Map<UUID, Set<TickAction>> byMenuId = new HashMap<>();
        List<UUID> roleIds = userRoleRepository.findAllByUserIdOrderByRoleCodeAsc(userId).stream()
                .map(UserRole::getRoleId).toList();
        if (!roleIds.isEmpty()) {
            for (RoleMenu row : roleMenuRepository.findAllByRoleIdIn(roleIds)) {
                Set<TickAction> ticked = byMenuId.computeIfAbsent(row.getMenuItemId(),
                        id -> EnumSet.noneOf(TickAction.class));
                for (TickAction action : TickAction.values()) {
                    if (row.allows(action)) {
                        ticked.add(action);
                    }
                }
            }
        }
        for (UserMenuGrant grant : userMenuGrantRepository.findAllByUserId(userId)) {
            Set<TickAction> ticked = byMenuId.computeIfAbsent(grant.getMenuItemId(),
                    id -> EnumSet.noneOf(TickAction.class));
            for (TickAction action : TickAction.values()) {
                Boolean choice = grant.choice(action);
                if (Boolean.TRUE.equals(choice)) {
                    ticked.add(action);
                } else if (Boolean.FALSE.equals(choice)) {
                    ticked.remove(action);
                }
            }
        }

        Map<String, Set<TickAction>> byCode = new HashMap<>();
        byMenuId.forEach((menuId, ticked) -> {
            String code = codeById.get(menuId);
            if (code != null && !ticked.isEmpty()) {
                byCode.put(code, Set.copyOf(ticked));
            }
        });
        return Map.copyOf(byCode);
    }

    /** Locked codes plus every descendant of a locked group. */
    private Set<String> lockedCodes(UUID companyId, List<MenuItem> menus) {
        Set<String> locked = companyMenuLockRepository.findAllByCompanyId(companyId).stream()
                .map(CompanyMenuLock::getMenuCode).collect(Collectors.toCollection(HashSet::new));
        if (locked.isEmpty()) {
            return Set.of();
        }
        Map<UUID, MenuItem> byId = menus.stream().collect(Collectors.toMap(MenuItem::getId, m -> m));
        for (MenuItem menu : menus) {
            MenuItem ancestor = menu.getParentId() == null ? null : byId.get(menu.getParentId());
            int depth = 0;
            while (ancestor != null && depth++ < 20) {
                if (locked.contains(ancestor.getCode())) {
                    locked.add(menu.getCode());
                    break;
                }
                ancestor = ancestor.getParentId() == null ? null : byId.get(ancestor.getParentId());
            }
        }
        return Set.copyOf(locked);
    }
}
