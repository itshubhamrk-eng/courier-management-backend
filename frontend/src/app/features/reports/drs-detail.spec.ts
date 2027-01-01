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
import { NotDeliveredService } from '@features/shipment-movement/not-delivered/not-delivered.service';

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
        { provide: AuthService, useValue: { user: signal(null), roles: () => [], permissions: () => [], companyName: () => '', companyLogo: () => null } },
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

describe('DrsDetailPage: Not delivered', () => {
  const ship = (n: string, status: string) => ({
    shipmentId: n, shipmentNumber: n, trackingNumber: n, receiverName: `To ${n}`, receiverAddress: 'A', receiverContact: '1',
    paymentModeId: 'p', netAmount: 100, status, numberOfPackages: 1, actualWeight: 1
  });
  const drsDetail = vi.fn(() => of({
    drsNumber: 'DRS1', deliveryBranchId: 'b', runDate: '2026-12-08',
    shipments: [ship('S1', 'OUT_FOR_DELIVERY'), ship('S2', 'DELIVERED'), ship('S3', 'IN_SCAN')]
  }));
  const open = vi.fn();

  function create(roles: string[] | (() => string[])) {
    const rolesOf = typeof roles === 'function' ? roles : () => roles;
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { params: { deliveryUserId: 'none', deliveryBranchId: 'b', runDate: '2026-12-08' }, queryParams: {} } } },
        { provide: AuthService, useValue: { user: signal(null), roles: rolesOf, permissions: () => [], companyName: () => '', companyLogo: () => null } },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: CompanyProfileService, useValue: { get: () => of(null) } },
        { provide: VehicleService, useValue: { list: () => of([]) } },
        { provide: PrintLogService, useValue: { history: () => of({ count: 0 }) } },
        { provide: MasterDataService, useValue: { options: () => of([]), list: () => of({ content: [] }), branchDirectory: () => of([]) } },
        { provide: ShipmentMovementService, useValue: { userOptions: () => of([]), userDirectory: () => of(new Map()), drsDetail } },
        { provide: NotDeliveredService, useValue: { open } }
      ]
    });
    const f = TestBed.createComponent(DrsDetailPage);
    f.detectChanges();
    return f;
  }
  const cardsWith = (el: HTMLElement) => Array.from(el.querySelectorAll('.ship'))
    .filter((c) => Array.from(c.querySelectorAll('button')).some((b) => b.textContent?.includes('Not delivered')))
    .map((c) => c.querySelector('h3')!.textContent);

  it('offers Not delivered on parcels still out for delivery, and reloads the DRS after', () => {
    open.mockReset().mockReturnValue(of({ attemptNo: 1, outcome: 'RETRY' }));
    const f = create(['BRANCH_MANAGER']);
    const el = f.nativeElement as HTMLElement;
    expect(cardsWith(el)).toEqual(['S1']);
    drsDetail.mockClear();
    Array.from(el.querySelectorAll('.ship button')).find((b) => b.textContent?.includes('Not delivered'))!
      .dispatchEvent(new Event('click'));
    expect(open).toHaveBeenCalledWith({ shipmentId: 'S1', shipmentNumber: 'S1' }, expect.any(Function));
    expect(drsDetail).toHaveBeenCalledTimes(1);
  });

  it('is not offered to a report-only reader', () => {
    const f = create(['ACCOUNTS']);
    expect(cardsWith(f.nativeElement as HTMLElement)).toEqual([]);
  });

  it('follows a role change after the page is open', () => {
    const roles = signal(['ACCOUNTS']);
    const f = create(roles);
    expect(cardsWith(f.nativeElement as HTMLElement)).toEqual([]);
    roles.set(['BRANCH_MANAGER']);
    f.detectChanges();
    expect(cardsWith(f.nativeElement as HTMLElement)).toEqual(['S1']);
  });
});
