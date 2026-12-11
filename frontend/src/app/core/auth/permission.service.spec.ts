import { TestBed } from '@angular/core/testing';
import { AuthService } from './auth.service';
import { PermissionService } from './permission.service';

describe('PermissionService.canListUsers', () => {
  function svc(roles: string[], permissions: string[]): PermissionService {
    TestBed.configureTestingModule({
      providers: [{ provide: AuthService, useValue: { roles: () => roles, permissions: () => permissions } }]
    });
    return TestBed.inject(PermissionService);
  }

  it('is true for a built-in role, which the backend already admits on role', () => {
    expect(svc(['BRANCH_MANAGER'], []).canListUsers()).toBe(true);
  });

  it('is false for a custom-role user without USER_READ, so pages skip the staff lookup', () => {
    expect(svc(['CRM'], ['NOTIFICATION_READ']).canListUsers()).toBe(false);
  });

  it('is true for a custom-role user who holds USER_READ', () => {
    expect(svc(['CRM'], ['USER_READ']).canListUsers()).toBe(true);
  });
});

describe('PermissionService.canAccess', () => {
  function svc(roles: string[], permissions: string[]): PermissionService {
    TestBed.configureTestingModule({
      providers: [{ provide: AuthService, useValue: { roles: () => roles, permissions: () => permissions } }]
    });
    return TestBed.inject(PermissionService);
  }

  it('admits a granted permission even when the role is not listed (Finance User + CUSTOMER_CREATE)', () => {
    expect(svc(['FINANCE_USER'], ['CUSTOMER_CREATE'])
      .canAccess({ roles: ['COMPANY_ADMIN', 'BOOKING_OPERATOR'], permissions: ['CUSTOMER_CREATE'] })).toBe(true);
  });

  it('refuses a listed role whose permission was revoked', () => {
    expect(svc(['BOOKING_OPERATOR'], [])
      .canAccess({ roles: ['BOOKING_OPERATOR'], permissions: ['CUSTOMER_CREATE'] })).toBe(false);
  });

  it('decides on roles alone when no permission code is given: listed role admitted', () => {
    expect(svc(['BOOKING_OPERATOR'], []).canAccess({ roles: ['BOOKING_OPERATOR'] })).toBe(true);
  });

  it('decides on roles alone when no permission code is given: other role refused', () => {
    expect(svc(['FINANCE_USER'], ['CUSTOMER_CREATE']).canAccess({ roles: ['BOOKING_OPERATOR'] })).toBe(false);
  });

  it('admits a custom-role user on the permission alone', () => {
    expect(svc(['DEPOT_CLERK'], ['BRANCH_UPDATE'])
      .canAccess({ roles: ['COMPANY_ADMIN'], permissions: ['BRANCH_UPDATE'] })).toBe(true);
  });

  it('admits when nothing is required', () => {
    expect(svc([], []).canAccess({})).toBe(true);
  });
});
