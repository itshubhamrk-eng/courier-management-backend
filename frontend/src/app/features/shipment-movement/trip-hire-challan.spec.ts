import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { SettingsService } from '@features/settings/settings.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ShipmentMovementService } from './shipment-movement.service';
import { TripHireChallan } from './trip-hire-challan';

/** Anything a page-load lookup asks for answers with an empty list. */
const emptyService = () => new Proxy({}, { get: (_t, key) => key === 'then' ? undefined : () => of([]) });

describe('TripHireChallan cancel of a dispatched manifest', () => {
  const cancelDispatched = vi.fn();
  const prompt = vi.fn();
  const notify = { error: vi.fn(), success: vi.fn() };
  const get = vi.fn();

  function open(o: { role?: string; status?: string; shipmentCount?: number; statuses?: string[] } = {}) {
    const statuses = o.statuses ?? ['DISPATCHED', 'DISPATCHED'];
    const manifest = {
      id: 'm1', manifestNumber: 'MFT-270102-3146', bookingBranchId: 'hub', deliveryBranchId: 'test',
      status: o.status ?? 'DISPATCHED', shipmentCount: o.shipmentCount ?? statuses.length
    };
    get.mockReset().mockReturnValue(of({ ...manifest, status: 'COMPLETED' }));
    cancelDispatched.mockReset().mockReturnValue(of({ ...manifest, status: 'CANCELLED' }));
    prompt.mockReset().mockReturnValue(of('Wrong branch'));
    notify.error.mockReset(); notify.success.mockReset();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: (r: string[]) => r.includes(o.role ?? 'COMPANY_ADMIN') } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: notify },
        { provide: DialogService, useValue: { prompt } },
        { provide: ActingBranchService, useValue: { effectiveId: signal(null), canAct: () => false } },
        { provide: CompanyProfileService, useFactory: emptyService },
        { provide: VehicleService, useFactory: emptyService },
        { provide: MasterDataService, useFactory: emptyService },
        { provide: SettingsService, useFactory: emptyService },
        { provide: ShipmentMovementService, useFactory: emptyService },
        { provide: PrintLogService, useValue: { history: () => of({ count: 0 }) } },
        { provide: ManifestService, useValue: {
          list: (q: { search?: string }) => of({ content: q.search ? [manifest] : [] }),
          shipments: () => of(statuses.map((status, i) => ({ id: `s${i}`, shipmentNumber: `65068${i}`, status }))),
          get, cancelDispatched
        } }
      ]
    });
    TestBed.overrideComponent(TripHireChallan, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const f = TestBed.createComponent(TripHireChallan);
    f.detectChanges();
    f.componentInstance.searchControl.setValue('MFT-270102-3146');
    f.componentInstance.search();
    f.detectChanges();
    return f;
  }
  const button = (f: ReturnType<typeof open>) => Array.from<HTMLButtonElement>(f.nativeElement.querySelectorAll('button'))
    .find((b) => b.textContent?.includes('Cancel Manifest'));

  it('sends the typed reason, then goes back to the list', () => {
    const f = open();
    button(f)!.click();
    f.detectChanges();
    expect(cancelDispatched).toHaveBeenCalledWith('m1', 'Wrong branch');
    expect(notify.success).toHaveBeenCalled();
    expect(f.componentInstance.manifest()).toBeNull();
  });

  it('does nothing when the reason box is closed', () => {
    const f = open();
    prompt.mockReturnValue(of(undefined));
    button(f)!.click();
    expect(cancelDispatched).not.toHaveBeenCalled();
  });

  it('is shown to the Company Admin only', () => {
    expect(button(open({ role: 'HUB_MANAGER' }))).toBeUndefined();
  });

  it.each([
    ['not dispatched yet', { status: 'CREATED', statuses: ['MANIFEST_CREATED'] }],
    ['already cancelled', { status: 'CANCELLED' }],
    ['one shipment received', { statuses: ['DISPATCHED', 'IN_SCAN'] }],
    ['one shipment received at a hub and off the manifest', { statuses: ['DISPATCHED'], shipmentCount: 2 }]
  ])('is hidden when %s', (_name, state) => {
    expect(button(open(state))).toBeUndefined();
  });

  it('shows the refusal and the manifest as it is now', () => {
    const f = open();
    cancelDispatched.mockReturnValue(throwError(() => ({ error: { message: 'already received' } })) as Observable<never>);
    button(f)!.click();
    f.detectChanges();
    expect(notify.error).toHaveBeenCalledWith('already received');
    expect(f.componentInstance.manifest()?.status).toBe('COMPLETED');
    expect(button(f)).toBeUndefined();
  });
});
