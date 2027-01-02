import { signal } from '@angular/core';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { LoadingSheet } from './loading-sheet';

describe('LoadingSheet never offers parcels still at the customer', () => {
  const list = vi.fn((_params: Record<string, unknown>) => of({ content: [] }));

  function open(me: string) {
    list.mockClear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { error: vi.fn(), success: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal(me), canAct: () => false } },
        { provide: MasterDataService, useValue: {
          branchDirectory: () => of([
            { id: 'hub1', branchName: 'Pune Hub', branchCode: 'H1', branchType: 'HUB' },
            { id: 'br1', branchName: 'Camp', branchCode: 'B1', branchType: 'BRANCH' }
          ]),
          list: () => of({ content: [] })
        } },
        { provide: ShipmentService, useValue: { list } },
        { provide: ManifestService, useValue: { list: () => of({ content: [] }) } },
        { provide: PrintLogService, useValue: { counts: () => of({}) } },
        { provide: CompanyProfileService, useValue: { get: () => of(null) } },
        { provide: MatDialog, useValue: {} }
      ]
    });
    TestBed.overrideComponent(LoadingSheet, { set: { template: '', imports: [] } });
    const f = TestBed.createComponent(LoadingSheet);
    f.detectChanges();
    return f;
  }

  const queries = () => list.mock.calls.map(([params]) => params);

  it('leaves them out of the eligible destinations and the hub picker', () => {
    const f = open('hub1');
    f.componentInstance.createForm.get('deliveryBranchId')!.setValue('hub2');
    expect(queries().length).toBeGreaterThanOrEqual(2);
    expect(queries().some((q) => q['unassignedDeliveryBranch'])).toBe(true);
    for (const q of queries()) expect(q).toMatchObject({ awaitingPickup: false });
  });

  it('leaves them out of a chosen branch lane, routed and unrouted', () => {
    const f = open('hub1');
    list.mockClear();
    f.componentInstance.createForm.get('deliveryBranchId')!.setValue('br1');
    expect(queries().map((q) => !!q['nextLocationId'])).toEqual([true, false]);
    for (const q of queries()) expect(q).toMatchObject({ awaitingPickup: false });
  });
});
