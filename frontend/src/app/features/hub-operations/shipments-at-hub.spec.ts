import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';
import { ShipmentsAtHub } from './shipments-at-hub';

const ship = (i: number) => ({ id: `s${i}`, shipmentNumber: `SHP-${i}`, bookingBranchId: 'kol', status: 'READY_FOR_MANIFEST', chargeableWeight: 1 });

describe('ShipmentsAtHub', () => {
  const list = vi.fn();

  function create(total: number) {
    list.mockReset().mockImplementation((q: { page: number; size: number }) => {
      const from = q.page * q.size;
      const content = Array.from({ length: Math.max(0, Math.min(q.size, total - from)) }, (_, i) => ship(from + i));
      return of({ content, page: q.page, size: q.size, totalElements: total, totalPages: Math.ceil(total / q.size),
        first: q.page === 0, last: from + q.size >= total, hasNext: from + q.size < total });
    });
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal('hub1'), canAct: () => false } },
        { provide: ShipmentService, useValue: { list } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([
          { id: 'hub1', branchName: 'Pune', branchCode: 'HB-PUN', branchType: 'HUB' },
          { id: 'kol', branchName: 'Kolhapur', branchCode: 'CP-KOL', branchType: 'CP' },
          { id: 'kar', branchName: 'Karad', branchCode: 'CP-KRD', branchType: 'CP' }]) } }
      ]
    });
    TestBed.overrideComponent(ShipmentsAtHub, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const f = TestBed.createComponent(ShipmentsAtHub);
    f.detectChanges();
    return f;
  }

  it('lists every branch but this hub as a From branch', () => {
    const p = create(5).componentInstance;
    expect(p.fromOptions().map((o) => o.value)).toEqual(['kol', 'kar']);
  });

  it('asks the server for the picked From branch, from the first page', () => {
    const p = create(5).componentInstance;
    p.fromBranchControl.setValue('kar');
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ bookingBranchId: 'kar', page: 0, currentLocationId: 'hub1' }));
  });

  it('shows 20 rows, then appends the next 20 when the list is scrolled to its end', () => {
    const f = create(45);
    const p = f.componentInstance;
    expect(p.rows().length).toBe(20);
    expect(f.nativeElement.textContent).toContain('Showing 20 of 45');
    p.showMore();
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1 }));
    expect(p.rows().length).toBe(40);
    p.showMore();
    expect(p.rows().length).toBe(45);
    f.detectChanges();
    expect(f.nativeElement.textContent).not.toContain('Show more');
  });

  it('starts again from the first 20 when a filter changes', () => {
    const p = create(45).componentInstance;
    p.showMore();
    p.onSearch('SHP-1');
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ search: 'SHP-1', page: 0 }));
    expect(p.rows().length).toBe(20);
  });
});
