import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { ALL_ROWS } from '@core/models/page.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { ThcReport } from './thc-report';

const page = <T>(content: T[]) => ({ content, page: 0, size: content.length, totalElements: content.length, totalPages: 1, first: true, last: true, hasNext: false });

describe('ThcReport export', () => {
  afterEach(() => { vi.restoreAllMocks(); TestBed.resetTestingModule(); });

  it('has an Export Excel button that writes every dispatched manifest (ALL_ROWS) as .xlsx', async () => {
    const m = (n: string) => ({ id: n, manifestNumber: n, bookingBranchId: 'b1', deliveryBranchId: 'b1', vehicleId: 'v',
      driverName: 'Ravi', shipmentCount: 3, totalWeight: 4.5, totalPackages: 6, fuelCost: 100, dispatchedAt: '2026-12-05T10:00:00' });
    const manifests = { list: vi.fn().mockReturnValue(of(page([m('M1'), m('M2')]))), summary: vi.fn().mockReturnValue(of(null)) };
    TestBed.configureTestingModule({
      imports: [ThcReport],
      providers: [
        provideRouter([]),
        { provide: ManifestService, useValue: manifests },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'v', vehicleNumber: 'MH12' }]) } },
        { provide: ShipmentMovementService, useValue: { userOptions: () => of([]) } },
        { provide: AuthService, useValue: { user: signal(null) } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'b1', branchName: 'Pune', branchCode: 'PUN' }]) } }
      ]
    });
    const f = TestBed.createComponent(ThcReport);
    f.detectChanges();
    const btn = Array.from((f.nativeElement as HTMLElement).querySelectorAll('button')).find((b) => b.textContent?.includes('Export Excel'));
    expect(btn).toBeTruthy();

    const dl = captureDownload();
    f.componentInstance.exportExcel();
    expect(manifests.list).toHaveBeenLastCalledWith(expect.objectContaining({ size: ALL_ROWS, page: 0, dispatched: true }));
    expect(dl.type()).toBe(XLSX_TYPE);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['Manifest Finalization Report']);
    expect(rows.find((r) => r[0] === 'M1')).toEqual(['M1', expect.any(String), expect.any(String), 'MH12', 'Ravi', '3', '4.5', '6', '100', '05-12-2026']);
    expect(rows[rows.length - 1]).toEqual(['Total', '', '', '', '', '6', '9', '12', '200', '']);
  });
});
