import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { HubOperationsService } from './hub-operations.service';
import { HubOutScan } from './out-scan';

const mf = (i: number, to = i % 2 ? 'kol' : 'kar') =>
  ({ id: `m${i}`, manifestNumber: `MFT-${i}`, bookingBranchId: 'hub1', deliveryBranchId: to, shipmentCount: 1, totalWeight: 5 });

describe('HubOutScan list filters', () => {
  const shipmentList = vi.fn();

  function create(count: number) {
    vi.useFakeTimers();
    shipmentList.mockReset().mockReturnValue(of({ content: [{ manifestId: 'm30' }] }));
    TestBed.configureTestingModule({
      providers: [
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { error: vi.fn(), success: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal('hub1'), canAct: () => false } },
        { provide: HubOperationsService, useValue: { outScan: vi.fn() } },
        { provide: ShipmentService, useValue: { list: shipmentList } },
        { provide: ManifestService, useValue: { list: () => of({ content: Array.from({ length: count }, (_, i) => mf(i)) }) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([
          { id: 'kol', branchName: 'Kolhapur', branchCode: 'CP-KOL' }, { id: 'kar', branchName: 'Karad', branchCode: 'CP-KRD' }]) } }
      ]
    });
    TestBed.overrideComponent(HubOutScan, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const f = TestBed.createComponent(HubOutScan);
    f.detectChanges();
    return f;
  }
  const rows = (f: ReturnType<typeof create>) => f.nativeElement.querySelectorAll('.mrow').length;
  afterEach(() => vi.useRealTimers());

  it('shows 20 manifests, then 20 more on Show more', () => {
    const f = create(45);
    expect(rows(f)).toBe(20);
    expect(f.nativeElement.textContent).toContain('Showing 20 of 45');
    f.componentInstance.showMore();
    f.detectChanges();
    expect(rows(f)).toBe(40);
  });

  it('filters by To branch and by manifest number or destination as you type', () => {
    const f = create(6);
    const p = f.componentInstance;
    expect(p.toOptions().map((o) => o.value)).toEqual(['kar', 'kol']);
    p.toBranchControl.setValue('kol');
    expect(p.visible().map((m) => m.id)).toEqual(['m1', 'm3', 'm5']);
    p.toBranchControl.setValue(null);
    p.searchControl.setValue('mft-4');
    expect(p.visible().map((m) => m.id)).toEqual(['m4']);
    p.searchControl.setValue('karad');
    expect(p.visible().map((m) => m.id)).toEqual(['m0', 'm2', 'm4']);
  });

  it('finds a manifest past the first 20 by a shipment number the server matches', () => {
    const f = create(45);
    f.componentInstance.searchControl.setValue('SHP-XYZ');
    vi.advanceTimersByTime(300);
    f.detectChanges();
    expect(shipmentList).toHaveBeenCalledWith(expect.objectContaining({ search: 'SHP-XYZ' }));
    expect(rows(f)).toBe(1);
    expect(f.nativeElement.textContent).toContain('MFT-30');
  });
});
