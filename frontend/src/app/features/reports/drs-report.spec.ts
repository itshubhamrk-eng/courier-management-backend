import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { DrsReport } from './drs-report';

describe('DrsReport export', () => {
  afterEach(() => { vi.restoreAllMocks(); TestBed.resetTestingModule(); });

  it('writes every DRS run in the list (not one page) as .xlsx with totals', async () => {
    const run = (n: number) => ({ deliveryPersonName: `Ravi ${n}`, deliveryPersonMobile: '9000000001', deliveryBranchId: 'b1',
      runDate: '2026-12-08', drsNumber: `DRS${n}`, shipmentCount: 3, deliveredCount: 1, pendingCount: 2 });
    const runs = Array.from({ length: 150 }, (_, i) => run(i + 1));
    TestBed.configureTestingModule({
      imports: [DrsReport],
      providers: [
        provideRouter([]),
        { provide: ShipmentMovementService, useValue: { listDrs: () => of(runs), userOptions: () => of([]), userDirectory: () => of(new Map()) } },
        { provide: PrintLogService, useValue: { counts: () => of({ DRS1: 2 }) } },
        { provide: AuthService, useValue: { user: signal(null) } },
        { provide: NotificationService, useValue: { info: vi.fn(), error: vi.fn() } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]) } }
      ]
    });
    const f = TestBed.createComponent(DrsReport);
    f.detectChanges();
    const dl = captureDownload();
    const btn = Array.from((f.nativeElement as HTMLElement).querySelectorAll('button')).find((b) => b.textContent?.includes('Export Excel'))!;
    btn.click();

    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^drs-report-.*\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['DRS Report']);
    expect(rows.filter((r) => r[0]?.startsWith('DRS') && r[0] !== 'DRS No.' && r[0] !== 'DRS Report')).toHaveLength(150);
    expect(rows.find((r) => r[0] === 'DRS1')).toEqual(['DRS1', 'Ravi 1', '9000000001', 'b1', '', '08-12-2026', '3', '1', '2', '2']);
    expect(rows[rows.length - 1]).toEqual(['Total', '', '', '', '', '', '450', '150', '300', '']);
  });
});
