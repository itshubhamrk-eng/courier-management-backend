import { Injectable, computed, inject, signal } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { toSignal } from '@angular/core/rxjs-interop';
import { filter, map, startWith } from 'rxjs';
import { PermissionService } from '../auth/permission.service';
import { PartnerContextService } from '../auth/partner-context.service';
import { storage } from '../utils/storage.util';
import { MenuLockService } from './menu-lock.service';
import { MenuGrantService } from './menu-grant.service';
import { TicksService } from '../auth/ticks.service';
import { NAVIGATION } from './navigation.config';
import { NavNode } from './navigation.model';

const COLLAPSE_KEY = 'cs.sidebar.collapsed';
const EXPAND_KEY = 'cs.sidebar.expanded';

/** A Vendor only collects and delivers: these top-level groups, and inside
 *  Operations only the booking + delivery-desk leaves, are all its sidebar shows. */
const PARTNER_GROUPS = new Set(['dashboard', 'pdp-management', 'operations', 'finance', 'reports']);
const PARTNER_OPERATIONS = new Set([
  'booking', 'shipment-search', 'track', 'receive', 'pending-delivery', 'out-for-delivery', 'delivery'
]);

/**
 * The dynamic navigation. Filters the authored (or API-supplied) tree by permission, prunes
 * empty parents, and owns the sidebar's collapse + per-group expand state (both persisted).
 * No component makes a role decision — visibility flows through {@link PermissionService}.
 */
/** A hub has no wallet: its users do not see the wallet pages. */
const HUB_HIDDEN = new Set(['branch-wallet', 'wallet-transactions', 'topup-requests', 'wallet-recharge-report']);

/** A hub login works only the hub desk: book, track a shipment, receive manifests (scanning every
 *  label), see the shipments at the hub, build a manifest by scanning every label, then dispatch it
 *  with driver and vehicle; and deliver from the hub as a branch does (Pending Delivery, Generate
 *  DRS, Delivery — shown by the DELIVERY_* grants; Generate DRS sits under Hub Operations, see
 *  HUB_DRS). These leaves and nothing else: not Out Scan or Dispatch, and not the Operations
 *  manifest screens CP logins use. */
const HUB_MENU = new Set([
  'quick-booking', 'consignment-booking', 'track', 'hub-in-scan', 'hub-shipments', 'hub-load-sheet', 'hub-manifest-dispatch',
  'pending-delivery', 'out-for-delivery', 'delivery',
  // Reports menu for a hub login (2026-12-30): Hub Reports, Manifest Finalization, DRS.
  'hub-reports', 'thc-report', 'drs-report'
]);
/** On request (2026-12-30): a hub login finds Generate DRS under Hub Operations, not Operations.
 *  Same menu id, so the role's and user's ticks still decide it. */
const HUB_DRS = { id: 'out-for-delivery', group: 'hub-operations' };
/** ...and Hub Reports in the Reports menu, first, beside the Manifest and DRS reports. */
const HUB_REPORTS = { id: 'hub-reports', group: 'reports', title: 'Hub Reports' };
/** ...with Instant Booking, then Consignment Booking, at the very top of its menu. */
const HUB_TOP = ['quick-booking', 'consignment-booking'];

/** A Channel Partner (CP) login books one shipment at a time: no Instant, Bulk or Consignment Booking. */
const CP_HIDDEN = new Set(['quick-booking', 'bulk-booking', 'consignment-booking']);

/** Never in the sidebar, for any login. The TBB Customer Booking page still opens from its address. */
const ALWAYS_HIDDEN = new Set(['business-booking']);

/** Moves visible leaves out of their groups to the top of the menu, in the order given. */
function liftAllToTop(tree: NavNode[], ids: string[]): NavNode[] {
  return [...ids].reverse().reduce((t, id) => liftToTop(t, id), tree);
}

/** Moves a visible leaf into another group (appended last); prunes a group it leaves empty.
 *  No-op when the leaf or the target group is not visible. */
function moveLeafInto(tree: NavNode[], id: string, groupId: string, opts: { first?: boolean; title?: string } = {}): NavNode[] {
  if (!tree.some((n) => n.id === groupId && n.children?.length)) return tree;
  let found: NavNode | undefined;
  const rest = tree
    .map((n): NavNode | null => {
      if (!n.children?.length || n.id === groupId) return n;
      const kids = n.children.filter((c) => (c.id === id && !c.children?.length ? ((found = c), false) : true));
      return kids.length ? { ...n, children: kids } : null;
    })
    .filter((n): n is NavNode => n !== null);
  if (!found) return tree;
  const leaf = opts.title ? { ...found, title: opts.title } : found;
  return rest.map((n) => (n.id === groupId
    ? { ...n, children: opts.first ? [leaf, ...n.children!] : [...n.children!, leaf] } : n));
}

/** Moves a visible leaf out of its group to the top of the menu; prunes a group it leaves empty. */
function liftToTop(tree: NavNode[], id: string): NavNode[] {
  let found: NavNode | undefined;
  const rest = tree
    .map((n): NavNode | null => {
      if (!n.children?.length) return n;
      const kids = n.children.filter((c) => (c.id === id && !c.children?.length ? ((found = c), false) : true));
      return kids.length ? { ...n, children: kids } : null;
    })
    .filter((n): n is NavNode => n !== null);
  return found ? [found, ...rest] : tree;
}

@Injectable({ providedIn: 'root' })
export class NavigationService {
  private readonly perm = inject(PermissionService);
  private readonly router = inject(Router);
  private readonly partner = inject(PartnerContextService);
  private readonly menuLocks = inject(MenuLockService);
  private readonly menuGrants = inject(MenuGrantService);
  private readonly ticks = inject(TicksService);

  /** Desktop rail collapsed to icons — remembered across sessions. */
  readonly collapsed = signal<boolean>(storage.get(COLLAPSE_KEY) === '1');
  /** Explicit per-group open/closed choices (id → state); absent = follow the active route. */
  private readonly manualExpand = signal<Record<string, boolean>>(readJson(EXPAND_KEY));
  /** Optional API-supplied menu (flat rows assembled into a tree); falls back to the static config. */
  private readonly override = signal<NavNode[] | null>(null);

  /** Current URL, reactive, for active-route + auto-expand. */
  private readonly url = toSignal(
    this.router.events.pipe(
      filter((e): e is NavigationEnd => e instanceof NavigationEnd),
      map((e) => e.urlAfterRedirects),
      startWith(this.router.url)
    ),
    { initialValue: this.router.url }
  );

  /** The visible, permission-filtered, order-sorted menu tree. */
  readonly menu = computed<NavNode[]>(() => {
    const tree = this.filter(this.override() ?? NAVIGATION);
    if (!this.hubDeskOnly()) return tree;
    const moved = moveLeafInto(moveLeafInto(tree, HUB_DRS.id, HUB_DRS.group),
      HUB_REPORTS.id, HUB_REPORTS.group, { first: true, title: HUB_REPORTS.title });
    return liftAllToTop(moved, HUB_TOP);
  });

  /** Cut the menu down to the hub desk? Not for a custom role: its menus were ticked by an
   *  admin, and the hub on the account is often there only for the mobile app. */
  private hubDeskOnly(): boolean {
    return this.partner.isHub() && !this.menuGrants.customRolesOnly();
  }

  // ── collapse ──────────────────────────────────────────────────────────────
  toggleCollapsed(): void { this.setCollapsed(!this.collapsed()); }
  setCollapsed(v: boolean): void { this.collapsed.set(v); storage.set(COLLAPSE_KEY, v ? '1' : '0'); }

  // ── expand ────────────────────────────────────────────────────────────────
  /** A group is open when explicitly opened, or (by default) when it holds the active route. */
  isExpanded(node: NavNode): boolean {
    const manual = this.manualExpand()[node.id];
    return manual ?? this.isGroupActive(node);
  }
  toggle(node: NavNode): void {
    const next = { ...this.manualExpand(), [node.id]: !this.isExpanded(node) };
    this.manualExpand.set(next);
    storage.set(EXPAND_KEY, JSON.stringify(next));
  }
  /** Does any descendant route match the current URL? Drives active highlight + auto-expand. */
  isGroupActive(node: NavNode): boolean {
    return (node.children ?? []).some((c) =>
      c.children ? this.isGroupActive(c) : !!c.route && this.matches(c.route));
  }
  /** Exact match only — a sibling leaf's route (e.g. '/rates') must not "contain" another
   * leaf whose route happens to share that prefix (e.g. '/rates/calculator'), the same
   * pitfall Angular's own non-exact `routerLinkActive` has by default. */
  private matches(route: string): boolean {
    return this.url() === route;
  }

  // ── API seam ──────────────────────────────────────────────────────────────
  /** Replace the menu from a flat, API-supplied list (assembled by parentId + order). */
  setMenuFromApi(flat: NavNode[]): void { this.override.set(buildTree(flat)); }
  /** Revert to the built-in configuration. */
  resetMenu(): void { this.override.set(null); }

  // ── filtering ─────────────────────────────────────────────────────────────
  private filter(nodes: NavNode[], parentId?: string): NavNode[] {
    const partner = this.partner.isPartner();
    const hub = this.partner.isHub();
    const hubDesk = this.hubDeskOnly();
    const cp = this.partner.isCp();
    const locked = this.menuLocks.locked();
    const denied = this.menuGrants.denied();
    return [...nodes]
      .filter((n) => !locked.has(n.id))
      .filter((n) => !denied.has(n.id))
      .filter((n) => !ALWAYS_HIDDEN.has(n.id))
      .filter((n) => !cp || !CP_HIDDEN.has(n.id))
      .filter((n) => !hub || !HUB_HIDDEN.has(n.id))
      .filter((n) => !hubDesk || n.children?.length || HUB_MENU.has(n.id))
      .filter((n) => !partner || (parentId === undefined ? PARTNER_GROUPS.has(n.id)
        : parentId !== 'operations' || PARTNER_OPERATIONS.has(n.id)))
      .sort((a, b) => (a.order ?? 0) - (b.order ?? 0))
      .map((n): NavNode | null => {
        if (n.children?.length) {
          const kids = this.filter(n.children, n.id);
          return kids.length ? { ...n, children: kids, visible: true } : null; // prune empty parent
        }
        return this.canSee(n) ? { ...n, visible: true } : null;
      })
      .filter((n): n is NavNode => n !== null);
  }

  /** Public/structural nodes are always visible; the rest go through the permission service. */
  private canSee(node: NavNode): boolean {
    // A menu decided by permission ticks shows exactly when its Read box is ticked.
    if (node.tick) return this.ticks.can(node.tick.menu, node.tick.action);
    if (this.ticks.isSwitched(node.id)) return this.ticks.can(node.id, 'READ');
    if (!node.permission && !node.roles?.length) return true;
    // A role with menus assigned (every custom role, and a built-in role once an admin assigns
    // it menus) shows exactly those menus. Built-in roles with none assigned, and admin roles,
    // keep the authored `roles` rule; so does everyone while the menus fetch has not succeeded.
    if (this.menuGrants.drivesSidebar()) {
      if (this.menuGrants.allowed().has(node.id)) return true;
      const fallback = this.menuGrants.defaultRuleRoles();
      if (!fallback.length) return false;
      const roleOk = !node.roles?.length || node.roles.some((r) => fallback.includes(r));
      const permOk = !node.permission || this.perm.hasPermission(node.permission);
      return roleOk && permOk;
    }
    // Built-in rules decide, plus any menu ticked for this one user on User Permissions.
    // Both halves of the authored rule must hold: `roles` narrows to who could ever see the
    // menu, `permission` is this user's grant. PermissionService.canAccess checks only the
    // permission when one is set, which let a COMPANY_ADMIN holding DASHBOARD_READ /
    // COMPANY_READ see the SUPER_ADMIN-only Platform menus.
    if (this.menuGrants.allowed().has(node.id)) return true;
    const roleOk = !node.roles?.length || this.perm.hasAnyRole(node.roles);
    const permOk = !node.permission || this.perm.hasPermission(node.permission);
    return roleOk && permOk;
  }
}

function readJson(key: string): Record<string, boolean> {
  try { return JSON.parse(storage.get(key) ?? '{}') as Record<string, boolean>; } catch { return {}; }
}

/** Assemble a flat, `parentId`-linked list into a nested, order-sorted tree. */
function buildTree(flat: NavNode[]): NavNode[] {
  const byId = new Map<string, NavNode>(flat.map((n) => [n.id, { ...n, children: [] as NavNode[] }]));
  const roots: NavNode[] = [];
  for (const node of byId.values()) {
    const parent = node.parentId ? byId.get(node.parentId) : null;
    (parent ? parent.children! : roots).push(node);
  }
  const sort = (list: NavNode[]): NavNode[] => {
    list.sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
    for (const n of list) if (n.children?.length) sort(n.children); else delete n.children;
    return list;
  };
  return sort(roots);
}
