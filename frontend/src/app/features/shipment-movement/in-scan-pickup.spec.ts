import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { Manifest, Shipment } from '@core/models/shipment.model';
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

const manifest = (over: Partial<Manifest> = {}) => ({
  id: 'm1', manifestNumber: 'MFT-1', bookingBranchId: 'hub1', deliveryBranchId: 'hub1', deliveryMode: 'BRANCH_DELIVERY',
  status: 'DISPATCHED', shipmentCount: 1, pickupToHub: true, pickupFromName: 'Acme Traders, Beta Stores', ...over
}) as Manifest;
const shipment = { id: 's1', shipmentNumber: 'SHP-1', trackingNumber: 'AWB-1', status: 'DISPATCHED', numberOfPackages: 2, chargeableWeight: 1 } as unknown as Shipment;

describe('InScan pickup-to-hub manifest', () => {
  const inScan = vi.fn();

  function open(m: Manifest) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { error: vi.fn(), success: vi.fn() } },
        { provide: DialogService, useValue: { confirm: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal('hub1'), canAct: () => false } },
        { provide: ShipmentMovementService, useValue: { inScan } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'hub1', branchName: 'Pune Hub', branchCode: 'H1', branchType: 'HUB' }]) } },
        { provide: ShipmentService, useValue: { list: () => of({ content: [] }) } },
        { provide: ManifestService, useValue: { list: () => of({ content: [] }), shipments: () => of([shipment]) } }
      ]
    });
    TestBed.overrideComponent(InScan, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const f = TestBed.createComponent(InScan);
    f.detectChanges();
    f.componentInstance.receiveManifest(m);
    f.detectChanges();
    return f;
  }
  type Page = {
    toggleShipment(s: Shipment): void; toggleAll(): void; onPackageScan(): void; confirmReceive(): void;
    scannedOf(s: Shipment): number;
  };
  const page = (f: ReturnType<typeof open>) => f.componentInstance as unknown as Page;
  const boxes = (f: ReturnType<typeof open>) => f.nativeElement.querySelectorAll('input[type=checkbox]').length;

  it('has no tick boxes, shows the customers as From and asks for label scans only', () => {
    const f = open(manifest());
    expect(boxes(f)).toBe(0);
    const text = f.nativeElement.textContent;
    expect(text).toContain('Acme Traders, Beta Stores → Pune Hub');
    expect(f.nativeElement.innerHTML).toContain('Scan the barcode on each package label.');
    expect(f.nativeElement.innerHTML).not.toContain('tick a shipment');
  });

  it('cannot be received by row click or select all, only by scanning labels', () => {
    const f = open(manifest());
    page(f).toggleShipment(shipment);
    page(f).toggleAll();
    f.nativeElement.querySelector('tbody tr').click();
    expect(page(f).scannedOf(shipment)).toBe(0);
    f.componentInstance.packageScanControl.setValue('AWB-1-001');
    page(f).onPackageScan();
    expect(page(f).scannedOf(shipment)).toBe(1);
    inScan.mockReturnValue(of({ results: [], successCount: 0, failureCount: 0 }));
    page(f).confirmReceive();
    expect(inScan).toHaveBeenCalledWith(expect.objectContaining({ scannedPackages: ['AWB-1-001'] }));
  });

  it('keeps tick boxes and the branch name on other manifests', () => {
    const f = open(manifest({ pickupToHub: false, pickupFromName: null }));
    expect(boxes(f)).toBe(2);
    expect(f.nativeElement.textContent).toContain('Pune Hub (H1) → Pune Hub (H1)');
    expect(f.nativeElement.innerHTML).toContain('tick a shipment');
    page(f).toggleAll();
    expect(page(f).scannedOf(shipment)).toBe(2);
  });
});
