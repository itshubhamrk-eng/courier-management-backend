import { TestBed } from '@angular/core/testing';
import { describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { of, throwError } from 'rxjs';
import { PermissionService } from '@core/auth/permission.service';
import { NotificationService } from '@core/services/notification.service';
import { ChargeService } from '@features/charges/charge.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BranchChargeWaivers } from './branch-charge-waivers';

const charge = (id: string, chargeName: string, serviceTypeId = 's-1') =>
  ({ id, chargeName, serviceTypeId, status: 'ACTIVE' });

describe('BranchChargeWaivers', () => {
  function setup(opts: { admin?: boolean; waived?: { chargeId: string; chargeName: string }[];
                         charges?: ReturnType<typeof charge>[]; save?: unknown } = {}) {
    const charges = opts.charges ?? [charge('c-1', 'Docket Charge'), charge('c-2', 'Hamali')];
    const service = {
      waivers: vi.fn(() => of(opts.waived ?? [])),
      saveWaivers: vi.fn(() => opts.save ?? of([{ chargeId: 'c-2', chargeName: 'Hamali' }])),
      list: vi.fn(() => of({ content: charges }))
    };
    const notify = { success: vi.fn(), error: vi.fn() };
    TestBed.configureTestingModule({
      imports: [BranchChargeWaivers],
      providers: [
        provideNoopAnimations(),
        { provide: ChargeService, useValue: service },
        { provide: MasterDataService, useValue: {
          options: () => of([{ value: 's-1', label: 'Express' }, { value: 's-2', label: 'Surface' }])
        } },
        { provide: NotificationService, useValue: notify },
        { provide: PermissionService, useValue: { canAccess: () => opts.admin ?? false } }
      ]
    });
    const fixture = TestBed.createComponent(BranchChargeWaivers);
    fixture.componentRef.setInput('branchId', 'b-1');
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const button = (label: string) => Array.from(el.querySelectorAll('button'))
      .find((b) => b.textContent?.includes(label));
    const click = (label: string) => { button(label)!.click(); fixture.detectChanges(); };
    const tick = (label: string) => {
      const box = Array.from(el.querySelectorAll('mat-checkbox'))
        .find((c) => c.textContent?.trim() === label)!;
      box.querySelector('input')!.click();
      fixture.detectChanges();
    };
    const listed = () => Array.from(el.querySelectorAll('li'), (li) => li.textContent?.trim());
    return { fixture, el, service, notify, button, click, tick, listed };
  }

  it('lists the waived charges of the branch', () => {
    const { listed, service } = setup({ waived: [{ chargeId: 'c-1', chargeName: 'Docket Charge' }] });
    expect(service.waivers).toHaveBeenCalledWith('b-1');
    expect(listed()).toEqual(['Docket Charge']);
  });

  it('says every charge applies when nothing is waived', () => {
    expect(setup().el.textContent).toContain('None — every charge applies.');
  });

  it('names the service type when two charges share a name', () => {
    const { listed } = setup({
      charges: [charge('c-1', 'Docket Charge', 's-1'), charge('c-3', 'Docket Charge', 's-2')],
      waived: [{ chargeId: 'c-3', chargeName: 'Docket Charge' }]
    });
    expect(listed()).toEqual(['Docket Charge (Surface)']);
  });

  it('gives a non-admin no way to edit', () => {
    expect(setup({ admin: false }).button('Edit')).toBeUndefined();
  });

  it('lets an admin tick charges and save them', () => {
    const { click, tick, listed, service, notify, button } =
      setup({ admin: true, waived: [{ chargeId: 'c-1', chargeName: 'Docket Charge' }] });

    click('Edit');
    tick('Docket Charge');
    tick('Hamali');
    click('Save');

    expect(service.saveWaivers).toHaveBeenCalledWith('b-1', ['c-2']);
    expect(notify.success).toHaveBeenCalled();
    expect(listed()).toEqual(['Hamali']);
    expect(button('Save')).toBeUndefined();
  });

  it('keeps a waived charge that is no longer active in the saved set', () => {
    const { click, tick, service } =
      setup({ admin: true, waived: [{ chargeId: 'c-9', chargeName: 'Old Fee' }] });

    click('Edit');
    tick('Hamali');
    click('Save');

    expect(service.saveWaivers).toHaveBeenCalledWith('b-1', ['c-9', 'c-2']);
  });

  it('stays in edit mode and reports a failed save', () => {
    const { click, tick, notify, button } =
      setup({ admin: true, save: throwError(() => ({ error: { message: 'No such charge' } })) });

    click('Edit');
    tick('Hamali');
    click('Save');

    expect(notify.error).toHaveBeenCalledWith('No such charge');
    expect(button('Save')).toBeDefined();
  });
});
