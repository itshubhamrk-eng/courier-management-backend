import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { Observable, isObservable, of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';
import { hubLandingGuard } from '../guards/hub-landing.guard';
import { AuthService } from './auth.service';
import { PartnerContextService } from './partner-context.service';

function setup(role: string, branchType: string) {
  TestBed.configureTestingModule({
    providers: [
      { provide: AuthService, useValue: {
        user: () => ({ branchId: 'b1' }),
        hasRole: (r: string) => r === role,
        hasAnyRole: (rs: string[]) => rs.includes(role)
      } },
      { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'b1', branchType }]) } },
      { provide: Router, useValue: { createUrlTree: (c: string[]) => c[0] } }
    ]
  });
}

function context(role: string, branchType: string): PartnerContextService {
  setup(role, branchType);
  const service = TestBed.inject(PartnerContextService);
  TestBed.flushEffects();
  return service;
}

function landing(): unknown {
  const result = TestBed.runInInjectionContext(() => hubLandingGuard({} as never, {} as never));
  let value: unknown = result;
  if (isObservable(result)) (result as Observable<unknown>).subscribe((v) => (value = v));
  return value;
}

describe('a user assigned to a branch', () => {
  it('keeps the full website menu when they are a company admin, whatever the branch type', () => {
    for (const type of ['HUB', 'CP', 'PICKUP_DELIVERY_PARTNER']) {
      const c = context('COMPANY_ADMIN', type);
      expect([c.isHub(), c.isCp(), c.isPartner()]).toEqual([false, false, false]);
      TestBed.resetTestingModule();
    }
  });

  it('gets the menu of their branch type otherwise', () => {
    expect(context('HUB_MANAGER', 'HUB').isHub()).toBe(true);
    TestBed.resetTestingModule();
    expect(context('BOOKING_OPERATOR', 'CP').isCp()).toBe(true);
  });

  it('lands on the hub dashboard as a hub manager, not as a company admin', () => {
    setup('HUB_MANAGER', 'HUB');
    expect(landing()).toBe('/hub-operations/dashboard');
    TestBed.resetTestingModule();
    setup('COMPANY_ADMIN', 'HUB');
    expect(landing()).toBe(true);
  });
});
