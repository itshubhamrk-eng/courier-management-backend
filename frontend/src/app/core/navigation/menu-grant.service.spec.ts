import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { of } from 'rxjs';
import { ApiService } from '../services/api.service';
import { AuthService } from '../auth/auth.service';
import { MenuGrantService } from './menu-grant.service';

describe('MenuGrantService', () => {
  function build(roles: string[], menuAssignedRoles: string[]) {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal({}), isAuthenticated: () => true, roles: signal(roles) } },
        { provide: ApiService, useValue: { get: () => of({ deniedMenus: [], allowedMenus: ['booking'], menuAssignedRoles }) } }
      ]
    });
    const s = TestBed.inject(MenuGrantService);
    TestBed.tick();
    return s;
  }

  it('lets assigned menus decide for a built-in role an admin assigned menus to', () => {
    const s = build(['BRANCH_MANAGER'], ['BRANCH_MANAGER']);
    expect(s.drivesSidebar()).toBe(true);
    expect(s.defaultRuleRoles()).toEqual([]);
  });

  it('keeps a built-in role with no menus assigned on its built-in rules', () => {
    const s = build(['BRANCH_MANAGER'], []);
    expect(s.drivesSidebar()).toBe(false);
  });

  it('never narrows a company admin by assigned menus', () => {
    const s = build(['COMPANY_ADMIN'], ['COMPANY_ADMIN']);
    expect(s.drivesSidebar()).toBe(false);
  });

  it('lets assigned menus decide for a custom role', () => {
    const s = build(['CRM'], []);
    expect(s.drivesSidebar()).toBe(true);
  });

  it('knows a user whose every role is a custom one', () => {
    const only = (roles: string[]) => {
      TestBed.resetTestingModule();
      return build(roles, []).customRolesOnly();
    };
    expect([only(['CRM']), only(['CRM', 'HUB_MANAGER']), only(['HUB_MANAGER']), only([])])
      .toEqual([true, false, false, false]);
  });
});
