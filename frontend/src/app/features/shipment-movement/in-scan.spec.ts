import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ShipmentMovementService } from './shipment-movement.service';
import { InScan } from './in-scan';

const manifest = (i: number) => ({
  id: `m${i}`, manifestNumber: `MFT-${i}`, bookingBranchId: 'kol', deliveryBranchId: 'hub1',
  status: 'DISPATCHED', shipmentCount: 1
});

describe('InScan Pending Manifests paging', () => {
  const shipmentList = vi.fn();

  function create(count: number) {
    vi.useFakeTimers();
    shipmentList.mockReset().mockReturnValue(of({ content: [{ manifestId: 'm24' }] }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { error: vi.fn(), success: vi.fn() } },
        { provide: DialogService, useValue: { confirm: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal('hub1'), canAct: () => false } },
        { provide: ShipmentMovementService, useValue: {} },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]) } },
        { provide: ShipmentService, useValue: { list: shipmentList } },
        { provide: ManifestService, useValue: {
          list: () => of({ content: Array.from({ length: count }, (_, i) => manifest(i)) }),
          shipments: (id: string) => of([{ id: `s-${id}`, shipmentNumber: `SHP-${id}`, trackingNumber: `AWB-${id}`, status: 'DISPATCHED', chargeableWeight: 1 }])
        } }
      ]
    });
    TestBed.overrideComponent(InScan, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const f = TestBed.createComponent(InScan);
    f.detectChanges();
    return f;
  }
  const cards = (f: ReturnType<typeof create>) => f.nativeElement.querySelectorAll('app-manifest-card').length;
  afterEach(() => vi.useRealTimers());

  it('shows the first 20, then 20 more on Show more', () => {
    const f = create(45);
    expect(cards(f)).toBe(20);
    expect(f.nativeElement.textContent).toContain('Showing 20 of 45');
    (f.componentInstance as unknown as { showMore(): void }).showMore();
    f.detectChanges();
    expect(cards(f)).toBe(40);
    (f.componentInstance as unknown as { showMore(): void }).showMore();
    f.detectChanges();
    expect(cards(f)).toBe(45);
    expect(f.nativeElement.textContent).not.toContain('Show more');
  });

  it('finds a manifest past the first page by a typed shipment number', () => {
    const f = create(45);
    f.componentInstance.scanControl.setValue('SHP-XYZ');
    vi.advanceTimersByTime(300);
    f.detectChanges();
    expect(shipmentList).toHaveBeenCalledWith(expect.objectContaining({ search: 'SHP-XYZ' }));
    expect(cards(f)).toBe(1);
    expect(f.nativeElement.textContent).toContain('MFT-24');
  });
});
