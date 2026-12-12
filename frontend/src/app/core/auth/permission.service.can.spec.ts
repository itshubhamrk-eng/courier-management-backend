import { TestBed } from '@angular/core/testing';
import { AuthService } from './auth.service';
import { PermissionService } from './permission.service';
import { TicksService } from './ticks.service';

function build(switched: string[], ticks: Record<string, string[]>, roles: string[], permissions: string[] = []) {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    providers: [
      { provide: AuthService, useValue: { roles: () => roles, permissions: () => permissions } },
      { provide: TicksService, useValue: {
        isSwitched: (menu: string) => switched.includes(menu),
        can: (menu: string, action: string) => !switched.includes(menu) || (ticks[menu] ?? []).includes(action)
      } }
    ]
  });
  return TestBed.inject(PermissionService);
}

describe('PermissionService.can', () => {
  it('a switched menu follows the tick and ignores the older rule', () => {
    const legacy = { roles: ['COMPANY_ADMIN'] };
    expect(build(['shipment-search'], { 'shipment-search': ['READ'] }, ['COMPANY_ADMIN'])
      .can('shipment-search', 'UPDATE', legacy)).toBe(false);
    expect(build(['shipment-search'], { 'shipment-search': ['UPDATE'] }, ['FRONT_DESK'])
      .can('shipment-search', 'UPDATE', legacy)).toBe(true);
  });

  it('a menu not switched yet follows the older rule when one is given', () => {
    const legacy = { roles: ['COMPANY_ADMIN'], permissions: ['SHIPMENT_UPDATE'] };
    expect(build([], {}, ['FRONT_DESK']).can('shipment-search', 'UPDATE', legacy)).toBe(false);
    expect(build([], {}, ['FRONT_DESK'], ['SHIPMENT_UPDATE']).can('shipment-search', 'UPDATE', legacy)).toBe(true);
  });

  it('a menu not switched yet with no older rule is allowed', () => {
    expect(build([], {}, ['FRONT_DESK']).can('manifest', 'DELETE')).toBe(true);
  });
});
