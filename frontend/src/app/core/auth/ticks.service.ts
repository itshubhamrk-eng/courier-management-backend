import { DestroyRef, Injectable, effect, inject, signal } from '@angular/core';
import { ApiService } from '../services/api.service';
import { API } from '../config/api-endpoints';
import { AuthService } from './auth.service';

/** The five boxes an admin ticks per menu. Print follows READ; export and file downloads follow DOWNLOAD. */
export type TickAction = 'CREATE' | 'READ' | 'UPDATE' | 'DELETE' | 'DOWNLOAD';

/** `GET /me/ticks`. */
export interface MyTicks {
  /** An admin: every box on every menu the server lists. */
  admin: boolean;
  /** Menu ids (navigation.config.ts) decided by ticks. Any other menu follows the older rules. */
  switchedMenus: string[];
  /** Per switched menu, what the user may do. A menu with nothing ticked, or locked, is absent. */
  ticks: Record<string, TickAction[]>;
  /** Reaches every branch of the company (an admin, or no branch of their own) and picks one. */
  allBranches?: boolean;
}

/** How often a signed-in user's ticks are read again, so an admin's change applies without re-login. */
const REFRESH_MS = 60_000;

/**
 * The signed-in user's permission ticks. This decides what the screens show; the server
 * checks the same ticks on every request.
 */
@Injectable({ providedIn: 'root' })
export class TicksService {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);

  private readonly switched = signal<ReadonlySet<string>>(new Set());
  private readonly byMenu = signal<Readonly<Record<string, readonly TickAction[]>>>({});
  private readonly _loaded = signal(false);
  private readonly _allBranches = signal<boolean | null>(null);
  /** Every branch (true), own branch only (false), or not known yet / fetch failed (null). */
  readonly allBranches = this._allBranches.asReadonly();
  /** True once the fetch for this session has answered, success or failure. */
  readonly loaded = this._loaded.asReadonly();

  constructor() {
    effect(() => {
      this.auth.user();
      if (!this.auth.isAuthenticated()) { this.reset(); return; }
      this.refresh();
    });
    const timer = setInterval(() => { if (this.auth.isAuthenticated()) this.refresh(); }, REFRESH_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  /** Is this menu decided by ticks? */
  isSwitched(menu: string): boolean { return this.switched().has(menu); }

  /**
   * May the user do `action` on `menu`? A menu not yet switched to ticks answers true: the
   * older role / permission rules on that screen still decide it.
   */
  can(menu: string, action: TickAction): boolean {
    if (!this.switched().has(menu)) return true;
    return (this.byMenu()[menu] ?? []).includes(action);
  }

  /** Read the ticks again now (after an admin saves permissions, and on the timer). */
  refresh(): void {
    this.api.get<MyTicks>(API.myTicks).subscribe({
      next: (r) => {
        this.switched.set(new Set(r.switchedMenus ?? []));
        this.byMenu.set(r.ticks ?? {});
        this._allBranches.set(typeof r.allBranches === 'boolean' ? r.allBranches : null);
        this._loaded.set(true);
      },
      // A failed read changes nothing on screen; the server still refuses what is not ticked.
      error: () => this._loaded.set(true)
    });
  }

  private reset(): void {
    this.switched.set(new Set());
    this.byMenu.set({});
    this._allBranches.set(null);
    this._loaded.set(false);
  }
}
