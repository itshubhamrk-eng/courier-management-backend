import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { firstValueFrom, isObservable, Observable } from 'rxjs';
import { AuthService } from '../auth/auth.service';
import { MenuGrantService } from '../navigation/menu-grant.service';
import { NavigationService } from '../navigation/navigation.service';
import { NavNode } from '../navigation/navigation.model';
import { roleGuard } from './role.guard';

const ROUTE = '/support/tickets';
const MENU_WITH_ROUTE: NavNode[] = [{ id: 'tickets', title: 'Tickets', icon: 't', route: ROUTE }];

describe('roleGuard for custom-role users', () => {
  function setup(opts: { roles: string[]; settled: boolean; menu: () => NavNode[]; drives?: boolean; allowed?: string[] }) {
    const settled = signal(opts.settled);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: {
          roles: () => opts.roles,
          hasAnyRole: (req: string[]) => req.length === 0 || req.some((r) => opts.roles.includes(r)) } },
        { provide: NavigationService, useValue: { menu: opts.menu } },
        { provide: MenuGrantService, useValue: { settled, drivesSidebar: () => opts.drives ?? true,
          allowed: () => new Set(opts.allowed ?? []) } }
      ]
    });
    const route = { data: { roles: ['COMPANY_ADMIN'] } } as unknown as ActivatedRouteSnapshot;
    const result = TestBed.runInInjectionContext(() => roleGuard(route, { url: ROUTE } as RouterStateSnapshot));
    return { result, settled };
  }
  const target = (r: unknown) => TestBed.inject(Router).serializeUrl(r as UrlTree);

  it('waits for the menus fetch instead of bouncing a cold page load to /unauthorized', async () => {
    let menu: NavNode[] = [];
    const { result, settled } = setup({ roles: ['CRM'], settled: false, menu: () => menu });
    expect(isObservable(result)).toBe(true);
    menu = MENU_WITH_ROUTE;
    settled.set(true);
    expect(await firstValueFrom(result as Observable<boolean | UrlTree>)).toBe(true);
  });

  it('refuses a custom-role user once the menus are loaded and the route is not among them', async () => {
    const { result } = setup({ roles: ['CRM'], settled: true, menu: () => [] });
    const resolved = isObservable(result) ? await firstValueFrom(result) : result;
    expect(target(resolved)).toBe('/unauthorized');
  });

  it('admits a built-in role whose assigned menus include a page its built-in rule does not', async () => {
    const { result } = setup({ roles: ['BRANCH_MANAGER'], settled: true, menu: () => MENU_WITH_ROUTE });
    expect(result).toBe(true);
  });

  it('refuses a built-in role with no menus assigned on a page its rule does not allow', async () => {
    const { result } = setup({ roles: ['BRANCH_MANAGER'], settled: true, menu: () => MENU_WITH_ROUTE, drives: false });
    expect(target(result)).toBe('/unauthorized');
  });

  it('admits a built-in role with no role menus on a page ticked for that one user', () => {
    const { result } = setup({ roles: ['BRANCH_MANAGER'], settled: true, menu: () => MENU_WITH_ROUTE, drives: false, allowed: ['tickets'] });
    expect(result).toBe(true);
  });

  it('admits a built-in role synchronously', () => {
    const { result } = setup({ roles: ['COMPANY_ADMIN'], settled: false, menu: () => [] });
    expect(result).toBe(true);
  });
});

describe('roleGuard with route permissions', () => {
  function run(roles: string[], permissions: string[]) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: {
          roles: () => roles,
          permissions: () => permissions,
          hasAnyRole: (req: string[]) => req.length === 0 || req.some((r) => roles.includes(r)) } },
        { provide: NavigationService, useValue: { menu: () => [] } },
        { provide: MenuGrantService, useValue: { settled: signal(true), drivesSidebar: () => false, allowed: () => new Set<string>() } }
      ]
    });
    const route = { data: { roles: ['COMPANY_ADMIN'], permissions: ['CUSTOMER_CREATE'] } } as unknown as ActivatedRouteSnapshot;
    return TestBed.runInInjectionContext(() => roleGuard(route, { url: '/customers/new' } as RouterStateSnapshot));
  }

  it('admits a user holding a listed permission whatever their role', () => {
    expect(run(['FINANCE_USER'], ['CUSTOMER_CREATE'])).toBe(true);
  });

  it('still refuses a user with neither the role nor the permission', () => {
    const r = run(['FINANCE_USER'], ['CUSTOMER_READ']);
    expect(TestBed.inject(Router).serializeUrl(r as UrlTree)).toBe('/unauthorized');
  });
});
