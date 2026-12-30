import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { captureDownload, XLSX_TYPE } from '@shared/utils/xlsx-capture.testing';
import { DrsDetailPage } from './drs-detail';

describe('DrsDetailPage', () => {
  it('shows the DRS details with totals, one card per shipment, and exports every shipment to Excel', async () => {
    const ship = (n: string, over = {}) => ({
      shipmentId: n, shipmentNumber: n, trackingNumber: n, receiverName: `To ${n}`, receiverAddress: 'A', receiverContact: '1',
      paymentModeId: 'p', netAmount: 100, status: 'OUT_FOR_DELIVERY', numberOfPackages: 2, actualWeight: 2.5, ...over
    });
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { params: { deliveryUserId: 'none', deliveryBranchId: 'b', runDate: '2026-12-08' }, queryParams: {} } } },
        { provide: AuthService, useValue: { user: signal(null), companyName: () => '', companyLogo: () => null } },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: CompanyProfileService, useValue: { get: () => of(null) } },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'v', vehicleNumber: 'MH12TE0001', hired: true }]) } },
        { provide: PrintLogService, useValue: { history: () => of({ count: 0 }) } },
        { provide: MasterDataService, useValue: { options: () => of([{ value: 'p', label: 'Paid' }]), list: () => of({ content: [] }), branchDirectory: () => of([]) } },
        { provide: ShipmentMovementService, useValue: {
          userOptions: () => of([]), userDirectory: () => of(new Map()),
          drsDetail: () => of({
            drsNumber: 'DRS1', deliveryPersonName: 'Ravi', deliveryPersonMobile: '9000000001', deliveryBranchId: 'b', runDate: '2026-12-08',
            hireCharge: 500, vehicleIds: ['v'], shipments: [ship('S1'), ship('S2', { status: 'DELIVERED', numberOfPackages: 1 })]
          })
        } }
      ]
    });
    const f = TestBed.createComponent(DrsDetailPage);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const facts = Object.fromEntries(Array.from(el.querySelectorAll('[aria-label="DRS details"] dl > div'))
      .map((d) => [d.querySelector('dt')!.textContent, d.querySelector('dd')!.textContent]));
    expect(facts).toMatchObject({
      'DRS no.': 'DRS1', Driver: 'Ravi', Vehicle: 'MH12TE0001 (Hired)', 'Vehicle charge': '₹500', Vendor: '—',
      Shipments: '2', Delivered: '1', 'Total qty': '3', 'Total weight': '5 kg', 'Total amount': '₹200'
    });
    expect(Array.from(el.querySelectorAll('.ship h3')).map((h) => h.textContent)).toEqual(['S1', 'S2']);

    const dl = captureDownload();
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent?.includes('Export Excel'))!.click();
    expect(dl.type()).toBe(XLSX_TYPE);
    expect(dl.filename()).toMatch(/^drs-DRS1-.*\.xlsx$/);
    const rows = await dl.rows();
    expect(rows[0]).toEqual(['DRS Detail']);
    expect(rows.filter((r) => r[0] === 'S1' || r[0] === 'S2')).toHaveLength(2);
    expect(rows[rows.length - 1].slice(0, 8)).toEqual(['Total', '', '', '', '3', '5', '', '200']);
    vi.restoreAllMocks();
  });
});
