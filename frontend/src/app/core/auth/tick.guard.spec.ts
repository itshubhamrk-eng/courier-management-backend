import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { firstValueFrom, isObservable, Observable } from 'rxjs';
import { AuthService } from './auth.service';
import { PermissionService } from './permission.service';
import { TicksService } from './ticks.service';
import { MenuGrantService } from '../navigation/menu-grant.service';
import { NavigationService } from '../navigation/navigation.service';
import { tickGuard } from './tick.guard';

interface Setup {
  loaded?: boolean;
  switched?: string[];
  ticks?: Record<string, string[]>;
  roles?: string[];
  data?: Record<string, unknown>;
}

describe('tickGuard', () => {
  function setup(s: Setup) {
    const loaded = signal(s.loaded ?? true);
    const switched = s.switched ?? ['booking'];
    const roles = s.roles ?? [];
    TestBed.resetTestingModule();   // some tests build two setups
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: TicksService, useValue: {
          loaded,
          isSwitched: (menu: string) => switched.includes(menu),
          can: (menu: string, action: string) => !switched.includes(menu) || (s.ticks?.[menu] ?? []).includes(action)
        } },
        // What the older role guard needs, for a menu not decided by ticks yet.
        { provide: AuthService, useValue: {
          roles: () => roles, hasAnyRole: (req: string[]) => req.length === 0 || req.some((r) => roles.includes(r)) } },
        { provide: PermissionService, useValue: { hasAnyPermission: () => false } },
        { provide: NavigationService, useValue: { menu: () => [] } },
        { provide: MenuGrantService, useValue: { settled: signal(true), drivesSidebar: () => false, allowed: () => new Set<string>() } }
      ]
    });
    const route = { data: s.data ?? { tick: { menu: 'booking', action: 'READ' }, roles: ['COMPANY_ADMIN'] } } as unknown as ActivatedRouteSnapshot;
    const result = TestBed.runInInjectionContext(() => tickGuard(route, { url: '/shipments/new' } as RouterStateSnapshot));
    return { result, loaded };
  }
  const target = (r: unknown) => TestBed.inject(Router).serializeUrl(r as UrlTree);

  it('admits with the tick, whatever the roles on the route say', () => {
    expect(setup({ ticks: { booking: ['READ'] }, roles: ['FRONT_DESK'] }).result).toBe(true);
  });

  it('sends to /unauthorized without the tick, even for a role the route lists', () => {
    expect(target(setup({ ticks: {}, roles: ['COMPANY_ADMIN'] }).result)).toBe('/unauthorized');
  });

  it('checks the action the route names', () => {
    const data = { tick: { menu: 'booking', action: 'UPDATE' } };
    expect(target(setup({ ticks: { booking: ['READ'] }, data }).result)).toBe('/unauthorized');
    expect(setup({ ticks: { booking: ['READ', 'UPDATE'] }, data }).result).toBe(true);
  });

  it('waits for the ticks on a cold page load instead of bouncing', async () => {
    const { result, loaded } = setup({ loaded: false, ticks: { booking: ['READ'] } });
    expect(isObservable(result)).toBe(true);
    loaded.set(true);
    expect(await firstValueFrom(result as Observable<boolean | UrlTree>)).toBe(true);
  });

  it('falls back to the role rule for a menu not decided by ticks yet', () => {
    expect(setup({ switched: [], roles: ['COMPANY_ADMIN'] }).result).toBe(true);
    expect(target(setup({ switched: [], roles: ['FRONT_DESK'] }).result)).toBe('/unauthorized');
  });
});
