import { Injectable, Injector, computed, inject } from '@angular/core';
import { AuthService } from './auth.service';
import { TickAction, TicksService } from './ticks.service';
import { AppRole } from '../models/role.model';

const BUILT_IN_ROLES = new Set<string>(Object.values(AppRole));

/** What a guard or template asks about: any-of roles and/or any-of permission codes. */
export interface AccessRequirement {
  roles?: string[];
  permissions?: string[];
}

/**
 * Authorisation queries for the UI. This gates *what the user sees*; the backend
 * remains the real enforcement point. Roles come from the JWT today; permission codes
 * are consumed once the backend authorises on permissions — until then `permissions()`
 * is empty and role checks carry access, so nothing here fabricates rights.
 */
@Injectable({ providedIn: 'root' })
export class PermissionService {
  private readonly auth = inject(AuthService);
  private readonly injector = inject(Injector);

  /**
   * May the user do `action` on the menu `menu` (a navigation.config.ts id)? For a menu decided
   * by permission ticks this is the tick. For a menu not yet switched it is the older rule
   * `legacy` when one is given, and true otherwise.
   */
  can(menu: string, action: TickAction, legacy?: AccessRequirement): boolean {
    // Resolved on first use: role-only callers of this service never need the ticks fetch.
    const ticks = this.injector.get(TicksService);
    if (legacy && !ticks.isSwitched(menu)) return this.canAccess(legacy);
    return ticks.can(menu, action);
  }

  private readonly roleSet = computed(() => new Set(this.auth.roles()));
  private readonly permissionSet = computed(() => new Set(this.auth.permissions()));

  hasRole(role: string): boolean { return this.roleSet().has(role); }
  hasAnyRole(roles: string[]): boolean {
    return roles.length === 0 || roles.some((r) => this.roleSet().has(r));
  }

  /** True when the user has roles and none is a built-in one: their sidebar is their roles' menus. */
  isCustomOnly(): boolean {
    const roles = this.auth.roles();
    return roles.length > 0 && roles.every((r) => !BUILT_IN_ROLES.has(r));
  }

  /**
   * Whether a screen may call `GET /users` for a staff picker (agents, assignees). A built-in role
   * is admitted by the backend on its role; a custom-role user only with `USER_READ`. Pages that
   * merely *decorate* with names should skip the call otherwise, instead of toasting a 403.
   */
  canListUsers(): boolean { return !this.isCustomOnly() || this.hasPermission('USER_READ'); }

  hasPermission(code: string): boolean { return this.permissionSet().has(code); }
  hasAnyPermission(codes: string[]): boolean {
    return codes.length === 0 || codes.some((c) => this.permissionSet().has(c));
  }
  hasAllPermissions(codes: string[]): boolean {
    return codes.every((c) => this.permissionSet().has(c));
  }

  /**
   * Admits when there are no requirements. When permission codes are given, the user's
   * permission grants decide, whatever their role: a permission an admin granted always works,
   * and one revoked always hides the action. Roles decide only when no permission code is
   * given (role-only routes and actions with nothing granular to check). This matches the
   * backend, which admits on "<roles> or hasAuthority('<CODE>')".
   */
  canAccess(req: AccessRequirement): boolean {
    const roles = req.roles ?? [];
    const perms = req.permissions ?? [];
    if (roles.length === 0 && perms.length === 0) return true;
    if (perms.length > 0) return this.hasAnyPermission(perms);
    return this.hasAnyRole(roles);
  }
}
