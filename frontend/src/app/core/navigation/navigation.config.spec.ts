import { describe, expect, it } from 'vitest';
import { AppRole } from '../models/role.model';
import { NAVIGATION } from './navigation.config';
import { NavNode } from './navigation.model';

function leaf(id: string): NavNode {
  const stack = [...NAVIGATION];
  while (stack.length) {
    const node = stack.shift()!;
    if (node.id === id) {
      return node;
    }
    if (node.children) {
      stack.push(...node.children);
    }
  }
  throw new Error(`No nav node with id "${id}"`);
}

/**
 * The branch's four staff roles (Branch Manager, Booking Operator, Delivery Operator,
 * Accounts) each hold a different slice of DefaultRoleCatalog's permissions, so each
 * should see a different slice of the nav. These pin that mapping down.
 */
describe('NAVIGATION — branch staff visibility', () => {
  // Shipment Movement (V19) split "the road" in two: Manifest Creation/Manifest Finalization happen at the
  // booking branch (before the run leaves), In Scan/Out For Delivery/Deliver at the
  // delivery branch (after it arrives) — see MEMORY/modules/shipment-movement.md. The
  // aspirational placeholder this replaced had guessed the whole block was delivery-desk
  // work; the real module's own business flow says otherwise for the first two steps.
  it('the booking desk sees booking, manifest creation and dispatch, not masters or the delivery-branch steps', () => {
    expect(leaf('booking').roles).toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('manifest').roles).toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('dispatch').roles).toContain(AppRole.BOOKING_OPERATOR);
    // Masters is company-admin-only now — not even the booking desk's own lists.
    expect(leaf('vehicle-types').roles).not.toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('routes').roles).not.toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('receive').roles).not.toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('out-for-delivery').roles).not.toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('delivery').roles).not.toContain(AppRole.BOOKING_OPERATOR);
    expect(leaf('branch-wallet').roles).not.toContain(AppRole.BOOKING_OPERATOR);
  });

  it('the road sees in scan through delivery, not booking, manifest creation/dispatch, or masters', () => {
    expect(leaf('receive').roles).toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('out-for-delivery').roles).toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('delivery').roles).toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('manifest').roles).not.toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('dispatch').roles).not.toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('booking').roles).not.toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('vehicle-types').roles).not.toContain(AppRole.DELIVERY_OPERATOR);
    expect(leaf('branch-wallet').roles).not.toContain(AppRole.DELIVERY_OPERATOR);
  });

  it('the money desk sees the wallet, not the road', () => {
    expect(leaf('branch-wallet').roles).toContain(AppRole.ACCOUNTS);
    expect(leaf('wallet-transactions').roles).toContain(AppRole.ACCOUNTS);
    expect(leaf('finance-reports').roles).toContain(AppRole.ACCOUNTS);
    expect(leaf('dispatch').roles).not.toContain(AppRole.ACCOUNTS);
    expect(leaf('booking').roles).not.toContain(AppRole.ACCOUNTS);
  });

  it('every branch staff role reads the branch and shipment reports', () => {
    for (const role of [AppRole.BRANCH_MANAGER, AppRole.BOOKING_OPERATOR,
      AppRole.DELIVERY_OPERATOR, AppRole.ACCOUNTS]) {
      expect(leaf('booking-report').roles).toContain(role);
      expect(leaf('branch-reports').roles).toContain(role);
    }
  });

  it('MIS Report is its own menu right after Reports, open to whoever reads the Booking Report', () => {
    const group = NAVIGATION.find((n) => n.id === 'mis-reports')!;
    const reports = NAVIGATION.find((n) => n.id === 'reports')!;
    expect(group.title).toBe('MIS Report');
    expect(group.order!).toBeGreaterThan(reports.order!);
    expect(NAVIGATION.filter((n) => n.order! > reports.order! && n.order! < group.order!)).toEqual([]);
    expect(leaf('mis-report').route).toBe('/reports/mis');
    expect(leaf('mis-report').permission).toBe('REPORT_READ');
    expect(leaf('mis-report').roles).toEqual(leaf('booking-report').roles);
  });

  it('Rate Not Setup sits under Reports right after Booking Report, for Booking Report readers', () => {
    const kids = NAVIGATION.find((n) => n.id === 'reports')!.children!.map((c) => c.id);
    expect(kids[kids.indexOf('booking-report') + 1]).toBe('rate-not-setup-report');
    expect(leaf('rate-not-setup-report').title).toBe('Rate Not Setup');
    expect(leaf('rate-not-setup-report').route).toBe('/reports/rate-not-setup');
    expect(leaf('rate-not-setup-report').permission).toBe('REPORT_READ');
    expect(leaf('rate-not-setup-report').roles).toEqual(leaf('booking-report').roles);
  });

  it('none of the four branch-staff roles reach Administration', () => {
    for (const role of [AppRole.BOOKING_OPERATOR, AppRole.DELIVERY_OPERATOR, AppRole.ACCOUNTS]) {
      expect(leaf('users').roles).not.toContain(role);
      expect(leaf('roles').roles).not.toContain(role);
      expect(leaf('permissions').roles).not.toContain(role);
    }
  });

  it('has one customer menu: TBB Customer → Customer, no top-level Customers', () => {
    expect(() => leaf('customers')).toThrow();
    expect(leaf('business-customer').children?.map((c) => c.id)).toContain('business-customers');
  });
});

/**
 * SUPER_ADMIN is the platform tier — a company's own setup (Rate Master, Company
 * Settings, Branches, Masters) and day-to-day operations are not theirs to see.
 */
describe('NAVIGATION — SUPER_ADMIN excluded from company-side sections', () => {
  it('Rate Master is company and branch only', () => {
    for (const id of ['rates', 'rate-calculator']) {
      expect(leaf(id).roles).not.toContain(AppRole.SUPER_ADMIN);
      expect(leaf(id).roles).toContain(AppRole.COMPANY_ADMIN);
      expect(leaf(id).roles).toContain(AppRole.BRANCH_MANAGER);
    }
  });

  it('Company Settings, Branches and Masters are COMPANY_ADMIN only', () => {
    for (const id of ['company-settings', 'settings', 'branches',
      'vehicle-types', 'package-types', 'service-types', 'payment-modes', 'weight-slabs', 'routes']) {
      expect(leaf(id).roles).toEqual([AppRole.COMPANY_ADMIN]);
    }
  });

  it('Operations excludes SUPER_ADMIN but keeps COMPANY_ADMIN', () => {
    for (const id of ['booking', 'shipment-search', 'manifest', 'receive', 'dispatch',
      'out-for-delivery', 'delivery']) {
      expect(leaf(id).roles).not.toContain(AppRole.SUPER_ADMIN);
      expect(leaf(id).roles).toContain(AppRole.COMPANY_ADMIN);
    }
  });

  it('Finance excludes SUPER_ADMIN but keeps branch/finance roles', () => {
    expect(leaf('branch-wallet').roles).not.toContain(AppRole.SUPER_ADMIN);
    expect(leaf('branch-wallet').roles).toContain(AppRole.BRANCH_MANAGER);
    expect(leaf('branch-wallet').roles).toContain(AppRole.ACCOUNTS);
  });

  it('of the shared geography (under Masters) only Pincode is shown to COMPANY_ADMIN, unlike the company-only catalogues', () => {
    expect(leaf('global-pincodes').roles).toEqual([AppRole.SUPER_ADMIN, AppRole.COMPANY_ADMIN]);
    for (const id of ['global-countries', 'global-states', 'global-districts', 'global-cities', 'global-areas']) {
      expect(leaf(id).roles).toEqual([AppRole.SUPER_ADMIN]);
    }
    for (const id of ['vehicle-types', 'package-types', 'service-types', 'payment-modes', 'weight-slabs', 'routes']) {
      expect(leaf(id).roles).toEqual([AppRole.COMPANY_ADMIN]);
    }
  });
});

describe('NAVIGATION — security incidents', () => {
  it('is visible to COMPANY_ADMIN and PLATFORM_ADMIN only, not SUPER_ADMIN or branch roles', () => {
    expect(leaf('security-incidents').roles).toEqual([AppRole.COMPANY_ADMIN, AppRole.PLATFORM_ADMIN]);
    expect(leaf('security').roles).toEqual([AppRole.COMPANY_ADMIN, AppRole.PLATFORM_ADMIN]);
    expect(leaf('security-incidents').route).toBe('/security/incidents');
  });
});

describe('NAVIGATION — Consignment Booking', () => {
  // Moved from Operations to Hub Operations on request: hub managers book from their own hub,
  // an admin picks the Branch inline. Branch staff keep their own Shipment Booking page.
  it('is under Hub Operations right after the Dashboard and Instant Booking, for admins and hub managers', () => {
    const hub = NAVIGATION.find((n) => n.id === 'hub-operations')!.children!.map((c) => c.id);
    expect(hub.indexOf('consignment-booking')).toBe(hub.indexOf('hub-dashboard') + 2);
    expect(NAVIGATION.find((n) => n.id === 'operations')!.children!.some((c) => c.id === 'consignment-booking')).toBe(false);
    const node = leaf('consignment-booking');
    expect(node.route).toBe('/shipments/consignment');
    expect(node.roles).toEqual(expect.arrayContaining([AppRole.COMPANY_ADMIN, AppRole.HUB_MANAGER]));
    for (const role of [AppRole.BRANCH_MANAGER, AppRole.BOOKING_OPERATOR, AppRole.DELIVERY_OPERATOR]) {
      expect(node.roles).not.toContain(role);
    }
  });
});

describe('NAVIGATION — Instant Booking', () => {
  // Moved from Operations to Hub Operations on request, right after the hub Dashboard and
  // before Consignment Booking. Its roles are unchanged so no one who books on it loses it.
  it('is under Hub Operations right after the Dashboard, and no longer under Operations', () => {
    const hub = NAVIGATION.find((n) => n.id === 'hub-operations')!.children!.map((c) => c.id);
    expect(hub.indexOf('quick-booking')).toBe(hub.indexOf('hub-dashboard') + 1);
    expect(hub.indexOf('consignment-booking')).toBe(hub.indexOf('quick-booking') + 1);
    expect(NAVIGATION.find((n) => n.id === 'operations')!.children!.some((c) => c.id === 'quick-booking')).toBe(false);
    const node = leaf('quick-booking');
    expect(node.route).toBe('/shipments/quick');
    expect(node.roles).toEqual(expect.arrayContaining([AppRole.COMPANY_ADMIN, AppRole.HUB_MANAGER, AppRole.BOOKING_OPERATOR]));
  });
});

describe('NAVIGATION — Hub Operations receiving', () => {
  const hub = NAVIGATION.find((n) => n.id === 'hub-operations')!;

  it('calls hub In Scan "Manifest Receive"', () => {
    expect(hub.children!.find((c) => c.id === 'hub-in-scan')!.title).toBe('Manifest Receive');
  });

  it('has no Sorting entry', () => {
    expect(hub.children!.some((c) => c.id === 'hub-sorting')).toBe(false);
  });
});

describe('NAVIGATION — District to District Freight', () => {
  it('sits right after district-level-freight in Rate Master, for the same roles', () => {
    const ids = NAVIGATION.find((n) => n.id === 'rate-master')!.children!.map((c) => c.id);
    expect(ids.indexOf('district-to-district-freight')).toBe(ids.indexOf('district-level-freight') + 1);
    expect(leaf('district-to-district-freight').route).toBe('/district-to-district-freight');
    expect(leaf('district-to-district-freight').roles).toEqual(leaf('district-level-freight').roles);
  });

  it('CP Box Rates sits right after District to District Freight, company admin only', () => {
    const ids = NAVIGATION.find((n) => n.id === 'rate-master')!.children!.map((c) => c.id);
    expect(ids.indexOf('cp-box-rates')).toBe(ids.indexOf('district-to-district-freight') + 1);
    expect(leaf('cp-box-rates')).toMatchObject({ title: 'CP Box Rates', icon: 'inventory_2', route: '/cp-box-rates' });
    expect(leaf('cp-box-rates').roles).toEqual(['COMPANY_ADMIN']);
  });
});
