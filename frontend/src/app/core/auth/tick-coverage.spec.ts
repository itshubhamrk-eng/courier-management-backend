import { Route } from '@angular/router';
import { routes } from '../../app.routes';
import { NAVIGATION } from '../navigation/navigation.config';
import { NavNode } from '../navigation/navigation.model';
import { tickGuard, RouteTick } from './tick.guard';

/**
 * Menus decided by permission ticks. Keep in step with the server's `SwitchedMenus.BUILT_IN`
 * (backend .../company/application/SwitchedMenus.java): switching a module adds its codes to
 * both, and this spec then names every route still missing its tick.
 */
const SWITCHED_MENUS = ['booking', 'quick-booking', 'business-booking', 'consignment-booking', 'shipment-search', 'track',
  // Finance
  'branch-wallet', 'wallet-transactions', 'topup-requests', 'wallet-recharge-report', 'finance-reports'];

interface FlatRoute { path: string; route: Route; }

function flatten(list: Route[], prefix = ''): FlatRoute[] {
  return list.flatMap((r) => {
    const path = [prefix, r.path ?? ''].filter(Boolean).join('/');
    return [{ path, route: r }, ...flatten(r.children ?? [], path)];
  });
}
function leaves(nodes: NavNode[]): NavNode[] {
  return nodes.flatMap((n) => (n.children?.length ? leaves(n.children) : [n]));
}

describe('permission tick coverage of routes', () => {
  const flat = flatten(routes);
  const nav = leaves(NAVIGATION);

  it('every switched menu has a route that asks for its Read tick', () => {
    const missing: string[] = [];
    for (const menu of SWITCHED_MENUS) {
      const leaf = nav.find((n) => n.id === menu);
      if (!leaf?.route) { missing.push(`${menu}: no sidebar entry with a route`); continue; }
      const path = leaf.route.replace(/^\//, '');
      const hit = flat.find((f) => f.path === path);
      const tick = hit?.route.data?.['tick'] as RouteTick | undefined;
      if (!hit) missing.push(`${menu}: no route for ${leaf.route}`);
      else if (tick?.menu !== menu || tick.action !== 'READ') missing.push(`${menu}: route ${leaf.route} has no data.tick { menu: '${menu}', action: 'READ' }`);
    }
    expect(missing).toEqual([]);
  });

  it('every route that names a tick is opened by tickGuard and names a real menu', () => {
    const ids = new Set(nav.map((n) => n.id));
    const wrong = flat
      .filter((f) => f.route.data?.['tick'])
      .filter((f) => !(f.route.canActivate ?? []).includes(tickGuard) || !ids.has((f.route.data!['tick'] as RouteTick).menu))
      .map((f) => f.path);
    expect(wrong).toEqual([]);
  });
});
