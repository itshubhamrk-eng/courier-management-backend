import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { provideRouter } from '@angular/router';
import { PermissionService } from '../auth/permission.service';
import { PartnerContextService } from '../auth/partner-context.service';
import { TicksService } from '../auth/ticks.service';
import { MenuLockService } from './menu-lock.service';
import { MenuGrantService } from './menu-grant.service';
import { NavigationService } from './navigation.service';
import { NavNode } from './navigation.model';

const TREE: NavNode[] = [
  { id: 'dashboard', title: 'Dashboard', icon: 'dashboard', route: '/dashboard', order: 1 },
  {
    id: 'support', title: 'Support', icon: 'support_agent', order: 2,
    children: [
      { id: 'tickets', title: 'Tickets', icon: 't', route: '/support/tickets', roles: ['COMPANY_ADMIN'] },
      { id: 'logs', title: 'Logs', icon: 'l', route: '/communication/logs', roles: ['COMPANY_ADMIN'] }
    ]
  },
  {
    id: 'platform', title: 'Platform', icon: 'p', order: 3,
    children: [
      { id: 'companies', title: 'Companies', icon: 'c', route: '/companies', permission: 'COMPANY_READ', roles: ['SUPER_ADMIN'] }
    ]
  }
];

interface Setup {
  /** Some role follows assigned menus (custom role, or built-in role with menus assigned). */
  drives: boolean;
  /** Roles still on the built-in rules. */
  fallback?: string[];
  allowed?: string[];
  denied?: string[];
  /** The signed-in user's roles, for the built-in rules. */
  roles?: string[];
  permissions?: string[];
  /** Menus decided by permission ticks, and what the user may do on each. */
  switched?: string[];
  ticks?: Record<string, string[]>;
  /** Signed in at a Channel Partner (CP) branch. */
  cp?: boolean;
  /** Signed in at a hub. */
  hub?: boolean;
  /** Every role held is one the company made itself (CRM, for example). */
  customRole?: boolean;
}

function leaves(nav: NavigationService): string[] {
  const out: string[] = [];
  const walk = (nodes: NavNode[]) => nodes.forEach((n) => (n.children?.length ? walk(n.children) : out.push(n.id)));
  walk(nav.menu());
  return out;
}

function build(s: Setup): NavigationService {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: PermissionService, useValue: {
        hasAnyRole: (roles: string[]) => roles.length === 0 || roles.some((r) => (s.roles ?? []).includes(r)),
        hasPermission: (code: string) => (s.permissions ?? []).includes(code)
      } },
      { provide: PartnerContextService, useValue: { isPartner: () => false, isHub: () => !!s.hub, isCp: () => !!s.cp } },
      { provide: MenuLockService, useValue: { locked: () => new Set<string>() } },
      { provide: TicksService, useValue: {
        isSwitched: (menu: string) => (s.switched ?? []).includes(menu),
        can: (menu: string, action: string) =>
          !(s.switched ?? []).includes(menu) || (s.ticks?.[menu] ?? []).includes(action)
      } },
      { provide: MenuGrantService, useValue: {
        denied: () => new Set(s.denied ?? []),
        allowed: () => new Set(s.allowed ?? []),
        drivesSidebar: signal(s.drives),
        customRolesOnly: signal(!!s.customRole),
        defaultRuleRoles: signal(s.fallback ?? [])
      } }
    ]
  });
  const nav = TestBed.inject(NavigationService);
  nav.setMenuFromApi(flat(TREE));
  return nav;
}

/** setMenuFromApi takes a flat parentId-linked list. */
function flat(tree: NavNode[]): NavNode[] {
  const out: NavNode[] = [];
  const walk = (nodes: NavNode[], parentId?: string) => nodes.forEach((n) => {
    const { children, ...rest } = n;
    out.push({ ...rest, parentId });
    if (children) walk(children, n.id);
  });
  walk(tree);
  return out;
}

describe('NavigationService permission ticks', () => {
  it('hides a switched leaf without the Read tick, whatever the role rule says', () => {
    const nav = build({ drives: false, roles: ['COMPANY_ADMIN'], switched: ['tickets'], ticks: {} });

    expect(leaves(nav)).toEqual(['dashboard', 'logs']);
  });

  it('shows a switched leaf with the Read tick, whatever the role rule says', () => {
    const nav = build({ drives: false, roles: [], switched: ['tickets'], ticks: { tickets: ['READ'] } });

    expect(leaves(nav)).toEqual(['dashboard', 'tickets']);
  });

  it('a switched leaf with only Create ticked stays hidden', () => {
    const nav = build({ drives: true, allowed: ['tickets'], switched: ['tickets'], ticks: { tickets: ['CREATE'] } });

    expect(leaves(nav)).toEqual(['dashboard']);
  });
});

describe('NavigationService role-menu visibility', () => {
  it('shows a custom-role user only the allowed leaves', () => {
    expect(leaves(build({ drives: true, allowed: ['tickets'] }))).toEqual(['dashboard', 'tickets']);
  });

  it('shows a custom-role user with no allowed menus only the public nodes', () => {
    expect(leaves(build({ drives: true, allowed: [] }))).toEqual(['dashboard']);
  });

  it('uses the built-in rules when no role has menus assigned or the fetch failed', () => {
    expect(leaves(build({ drives: false, allowed: [], roles: ['COMPANY_ADMIN'] }))).toEqual(['dashboard', 'tickets', 'logs']);
  });

  it('adds a menu ticked for that one user on top of the built-in rules', () => {
    expect(leaves(build({ drives: false, allowed: ['logs'], roles: [] }))).toEqual(['dashboard', 'logs']);
  });

  it('shows a built-in role with menus assigned exactly those menus, whatever its built-in rule says', () => {
    // Branch Manager is not in the authored roles of either leaf, and holds only Logs.
    expect(leaves(build({ drives: true, fallback: [], allowed: ['logs'] }))).toEqual(['dashboard', 'logs']);
  });

  it('adds the built-in rule of a second role that has no menus assigned', () => {
    const nav = build({ drives: true, fallback: ['COMPANY_ADMIN'], allowed: ['logs'] });
    expect(leaves(nav)).toEqual(['dashboard', 'tickets', 'logs']);
  });

  it('hides a menu denied for this user even when their role allows it', () => {
    expect(leaves(build({ drives: true, allowed: ['tickets', 'logs'], denied: ['logs'] }))).toEqual(['dashboard', 'tickets']);
  });
});

describe('NavigationService built-in rules', () => {
  it('hides a SUPER_ADMIN-only menu from a COMPANY_ADMIN who holds its permission', () => {
    const nav = build({ drives: false, roles: ['COMPANY_ADMIN'], permissions: ['COMPANY_READ'] });

    expect(leaves(nav)).toEqual(['dashboard', 'tickets', 'logs']);
    expect(nav.menu().map((n) => n.id)).not.toContain('platform');
  });

  it('shows that menu to a SUPER_ADMIN who holds its permission', () => {
    const nav = build({ drives: false, roles: ['SUPER_ADMIN'], permissions: ['COMPANY_READ'] });

    expect(leaves(nav)).toEqual(['dashboard', 'companies']);
  });

  it('hides it from a SUPER_ADMIN without its permission', () => {
    const nav = build({ drives: false, roles: ['SUPER_ADMIN'], permissions: [] });

    expect(leaves(nav)).toEqual(['dashboard']);
  });
});

describe('NavigationService borrowed tick', () => {
  const bulk: NavNode = {
    id: 'bulk-booking', title: 'Bulk Booking', icon: 'b', route: '/shipments/bulk', roles: ['COMPANY_ADMIN'],
    tick: { menu: 'quick-booking', action: 'CREATE' }
  };

  it('shows a node borrowing another menu\'s tick exactly when that tick is held', () => {
    const allowed = build({ drives: false, roles: [], switched: ['quick-booking'], ticks: { 'quick-booking': ['CREATE'] } });
    allowed.setMenuFromApi(flat([bulk]));
    expect(leaves(allowed)).toEqual(['bulk-booking']);

    TestBed.resetTestingModule();
    const denied = build({ drives: false, roles: ['COMPANY_ADMIN'], switched: ['quick-booking'], ticks: { 'quick-booking': ['READ'] } });
    denied.setMenuFromApi(flat([bulk]));
    expect(leaves(denied)).toEqual([]);
  });
});

describe('NavigationService hub login', () => {
  const ops: NavNode = {
    id: 'operations', title: 'Operations', icon: 'o', order: 5,
    children: [
      { id: 'booking', title: 'Shipment Booking', icon: 'b', route: '/shipments/new' },
      { id: 'quick-booking', title: 'Quick Booking', icon: 'q', route: '/shipments/quick' },
      { id: 'track', title: 'Track Shipment', icon: 't', route: '/track' },
      { id: 'manifest', title: 'Manifest Creation', icon: 'm', route: '/movement/loading-sheet' },
      { id: 'dispatch', title: 'Manifest Finalization', icon: 'd', route: '/movement/trip-hire-challan' },
      { id: 'receive', title: 'Manifest In Scan', icon: 'r', route: '/movement/in-scan' }
    ]
  };
  const hubOps: NavNode = {
    id: 'hub-operations', title: 'Hub Operations', icon: 'h', order: 5.5,
    children: [
      { id: 'hub-in-scan', title: 'Manifest Receive', icon: 'i', route: '/hub-operations/in-scan' },
      { id: 'hub-shipments', title: 'Shipments At Hub', icon: 's', route: '/hub-operations/shipments' },
      { id: 'hub-load-sheet', title: 'Manifest Creation', icon: 'l', route: '/hub-operations/load-sheet' },
      { id: 'hub-manifest-dispatch', title: 'Manifest Dispatch', icon: 'md', route: '/hub-operations/manifest-dispatch' },
      { id: 'hub-out-scan', title: 'Out Scan', icon: 'os', route: '/hub-operations/out-scan' },
      { id: 'hub-dispatch', title: 'Dispatch', icon: 'hd', route: '/hub-operations/dispatch' }
    ]
  };
  const hubOpsWithConsignment: NavNode = {
    ...hubOps,
    children: [
      { id: 'consignment-booking', title: 'Consignment Booking', icon: 'c', route: '/shipments/consignment' },
      ...hubOps.children!
    ]
  };
  const dash: NavNode = { id: 'dashboard', title: 'Dashboard', icon: 'd', route: '/dashboard', order: 1 };

  it('shows Quick Booking on top, then the hub receive, shipments-at-hub, create and dispatch screens', () => {
    const nav = build({ drives: false, hub: true });
    nav.setMenuFromApi(flat([dash, ops, hubOps]));
    expect(nav.menu().map((n) => n.id)).toEqual(['quick-booking', 'operations', 'hub-operations']);
    expect(nav.menu()[2].children!.map((n) => n.id)).toEqual(['hub-in-scan', 'hub-shipments', 'hub-load-sheet', 'hub-manifest-dispatch']);
  });

  it('keeps the full menu for other logins', () => {
    const nav = build({ drives: false });
    nav.setMenuFromApi(flat([dash, ops, hubOps]));
    expect(nav.menu().map((n) => n.id)).toEqual(['dashboard', 'operations', 'hub-operations']);
    expect(nav.menu()[1].children!.map((n) => n.id))
      .toEqual(['booking', 'quick-booking', 'track', 'manifest', 'dispatch', 'receive']);
  });

  it('puts Instant Booking and Consignment Booking on top for a hub login', () => {
    const nav = build({ drives: false, hub: true });
    nav.setMenuFromApi(flat([dash, ops, hubOpsWithConsignment]));
    expect(nav.menu().map((n) => n.id)).toEqual(['quick-booking', 'consignment-booking', 'operations', 'hub-operations']);
  });

  it('shows a hub manager Generate DRS under Hub Operations, once', () => {
    const delivery = ['DELIVERY_ASSIGN', 'DELIVERY_DELIVER', 'HUB_READ', 'HUB_OUT_SCAN', 'HUB_DISPATCH', 'HUB_EXCEPTION_MANAGE', 'REPORT_READ'];
    const nav = build({ drives: false, hub: true, roles: ['HUB_MANAGER'], permissions: delivery });
    nav.resetMenu(); // the real sidebar configuration
    const hubOps = nav.menu().find((n) => n.id === 'hub-operations')!;
    const ops = nav.menu().find((n) => n.id === 'operations')!;
    expect(hubOps.children!.map((n) => n.id)).toContain('out-for-delivery');
    expect(ops.children!.map((n) => n.id)).not.toContain('out-for-delivery');
    expect(leaves(nav).filter((id) => id === 'out-for-delivery')).toHaveLength(1);
    // Nothing else added to the hub desk (Hub Reports lives in the Reports menu).
    for (const id of ['hub-dashboard', 'hub-out-scan', 'hub-dispatch', 'hub-exceptions']) {
      expect(leaves(nav)).not.toContain(id);
    }
  });

  it('gives a hub manager its own Reports menu: Hub Reports, Manifest Finalization Report, DRS Report', () => {
    const nav = build({ drives: false, hub: true, roles: ['HUB_MANAGER'], permissions: ['REPORT_READ', 'HUB_READ'] });
    nav.resetMenu(); // the real sidebar configuration
    const reports = nav.menu().find((n) => n.id === 'reports')!;
    expect(reports.children!.map((n) => n.id)).toEqual(['hub-reports', 'drs-report', 'thc-report']);
    const hubOps = nav.menu().find((n) => n.id === 'hub-operations');
    expect(hubOps?.children?.map((n) => n.id) ?? []).not.toContain('hub-reports');
  });

  it('keeps the DRS screens from a hub login without the delivery grants', () => {
    const nav = build({ drives: false, hub: true, roles: ['HUB_MANAGER'], permissions: [] });
    nav.resetMenu();
    expect(leaves(nav)).not.toContain('out-for-delivery');
  });

  it('shows Track Shipment to a hub login', () => {
    const nav = build({ drives: false, hub: true });
    nav.setMenuFromApi(flat([dash, ops, hubOps]));
    expect(nav.menu().map((n) => n.id)).toEqual(['quick-booking', 'operations', 'hub-operations']);
    expect(nav.menu()[1].children!.map((n) => n.id)).toEqual(['track']);
  });

  it('keeps the menus ticked for a custom role at a hub, minus the wallet a hub does not have', () => {
    const finance: NavNode = {
      id: 'finance', title: 'Finance', icon: 'f', order: 9,
      children: [{ id: 'branch-wallet', title: 'Wallet', icon: 'w', route: '/wallet', roles: ['X'] }]
    };
    const support: NavNode = {
      id: 'support', title: 'Support', icon: 's', order: 8,
      children: [{ id: 'support-tickets', title: 'Tickets', icon: 't', route: '/support/tickets', roles: ['X'] }]
    };
    const s: Setup = { drives: true, hub: true, allowed: ['support-tickets', 'branch-wallet'] };
    const own = build({ ...s, customRole: true });
    own.setMenuFromApi(flat([support, finance]));
    expect(leaves(own)).toEqual(['support-tickets']);

    TestBed.resetTestingModule();
    const builtIn = build(s);
    builtIn.setMenuFromApi(flat([support, finance]));
    expect(leaves(builtIn)).toEqual([]);
  });

  it('does not add Quick Booking for a hub login that cannot see it', () => {
    const nav = build({ drives: false, hub: true, denied: ['quick-booking'] });
    nav.setMenuFromApi(flat([dash, ops, hubOps]));
    expect(nav.menu().map((n) => n.id)).toEqual(['operations', 'hub-operations']);
  });
});

describe('NavigationService booking menus', () => {
  const ops: NavNode = {
    id: 'operations', title: 'Operations', icon: 'o', order: 5,
    children: [
      { id: 'booking', title: 'Shipment Booking', icon: 'b', route: '/shipments/new' },
      { id: 'quick-booking', title: 'Instant Booking', icon: 'q', route: '/shipments/quick' },
      { id: 'bulk-booking', title: 'Bulk Booking', icon: 'u', route: '/shipments/bulk' },
      { id: 'business-booking', title: 'TBB Customer Booking', icon: 'tb', route: '/business-customer/booking' },
      { id: 'track', title: 'Track Shipment', icon: 't', route: '/track' }
    ]
  };
  const hubOps: NavNode = {
    id: 'hub-operations', title: 'Hub Operations', icon: 'h', order: 5.5,
    children: [
      { id: 'consignment-booking', title: 'Consignment Booking', icon: 'c', route: '/shipments/consignment' },
      { id: 'hub-in-scan', title: 'In Scan', icon: 'i', route: '/hub-operations/in-scan' }
    ]
  };
  const leaves = (nav: NavigationService) => nav.menu().flatMap((n) => n.children ? n.children.map((c) => c.id) : [n.id]);

  it('never shows TBB Customer Booking in the sidebar', () => {
    const nav = build({ drives: false });
    nav.setMenuFromApi(flat([ops, hubOps]));
    expect(leaves(nav)).not.toContain('business-booking');
    expect(leaves(nav)).toContain('booking');
  });

  it('hides Instant, Bulk and Consignment Booking from a CP login', () => {
    const nav = build({ drives: false, cp: true });
    nav.setMenuFromApi(flat([ops, hubOps]));
    expect(leaves(nav)).toEqual(['booking', 'track', 'hub-in-scan']);
  });
});

describe('NavigationService — District to District Freight', () => {
  const PAIR = ['district-level-freight', 'district-to-district-freight'];

  it('is filtered exactly like District Level Freight: CP, hub and menu ticks', () => {
    const cases: [Partial<Setup>, boolean][] = [
      [{}, true], [{ cp: true }, true], [{ hub: true }, false]
    ];
    for (const [extra, shown] of cases) {
      TestBed.resetTestingModule();
      const nav = build({ drives: false, roles: ['COMPANY_ADMIN'], ...extra });
      nav.resetMenu();
      expect(PAIR.map((id) => leaves(nav).includes(id))).toEqual([shown, shown]);
    }
    TestBed.resetTestingModule();
    const ticked = build({ drives: false, roles: ['COMPANY_ADMIN'], switched: ['district-to-district-freight'] });
    ticked.resetMenu();
    expect(leaves(ticked)).not.toContain('district-to-district-freight');
  });
});
