import { Injectable, computed, effect, inject, signal } from '@angular/core';
import { ApiService } from '../services/api.service';
import { API } from '../config/api-endpoints';
import { AuthService } from '../auth/auth.service';
import { AppRole } from '../models/role.model';

const BUILT_IN_ROLES = new Set<string>(Object.values(AppRole));
/** Never narrowed by assigned menus, so an admin cannot hide the screens that fix it. */
const ADMIN_ROLES = new Set<string>([AppRole.SUPER_ADMIN, AppRole.PLATFORM_ADMIN, AppRole.COMPANY_ADMIN]);

/**
 * Sidebar menus an admin explicitly unticked for the signed-in user on the User Permissions
 * screen, and the menus the user's roles hold on the role menu screen (node ids from
 * navigation.config.ts). Refetched whenever the session changes. A
 * failed fetch hides nothing: this only ever narrows the sidebar, and the backend stays the
 * enforcement point for data.
 */
@Injectable({ providedIn: 'root' })
export class MenuGrantService {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);

  private readonly _denied = signal<ReadonlySet<string>>(new Set());
  readonly denied = this._denied.asReadonly();

  /** Menus the user's roles hold (minus denied). Only trusted once {@link loaded} is true. */
  private readonly _allowed = signal<ReadonlySet<string>>(new Set());
  readonly allowed = this._allowed.asReadonly();
  /** False until a fetch succeeds, so a failed fetch falls back to the permission rule. */
  private readonly _loaded = signal(false);
  readonly loaded = this._loaded.asReadonly();
  /** True once the fetch for the current session has answered (success or failure), so a
   *  route guard can wait for it without hanging on an error. */
  private readonly _settled = signal(false);
  readonly settled = this._settled.asReadonly();

  /** The user's roles that have menus assigned on the role menu screen. */
  private readonly _assignedRoles = signal<ReadonlySet<string>>(new Set());

  /** Roles still shown by the built-in rules in navigation.config.ts: built-in roles with no
   *  menus assigned, and admin roles always. Custom roles never match those rules. */
  readonly defaultRuleRoles = computed(() => {
    const assigned = this._assignedRoles();
    return this.auth.roles().filter((r) =>
      BUILT_IN_ROLES.has(r) && (ADMIN_ROLES.has(r) || !assigned.has(r)));
  });

  /** True when at least one of the user's roles follows its assigned menus (a custom role, or
   *  a built-in role an admin assigned menus to), so {@link allowed} decides the sidebar. */
  readonly drivesSidebar = computed(() =>
    this._loaded() && this.defaultRuleRoles().length < this.auth.roles().length);

  /** True when every role the user holds is one the company made itself, so the menus ticked
   *  for it are the whole answer. */
  readonly customRolesOnly = computed(() => {
    const roles = this.auth.roles();
    return this._loaded() && roles.length > 0 && roles.every((r) => !BUILT_IN_ROLES.has(r));
  });

  constructor() {
    effect(() => {
      this.auth.user();
      if (!this.auth.isAuthenticated()) { this.reset(); return; }
      this._settled.set(false);
      this.api.get<{ deniedMenus: string[]; allowedMenus?: string[]; menuAssignedRoles?: string[] }>(API.myMenuGrants).subscribe({
        next: (r) => {
          this._denied.set(new Set(r.deniedMenus ?? []));
          this._allowed.set(new Set(r.allowedMenus ?? []));
          this._assignedRoles.set(new Set(r.menuAssignedRoles ?? []));
          this._loaded.set(r.allowedMenus !== undefined);
          this._settled.set(true);
        },
        error: () => { this.reset(); this._settled.set(true); }
      });
    });
  }

  private reset(): void {
    this._denied.set(new Set());
    this._allowed.set(new Set());
    this._assignedRoles.set(new Set());
    this._loaded.set(false);
    this._settled.set(false);
  }
}
