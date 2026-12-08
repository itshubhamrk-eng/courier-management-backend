import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { Manifest } from '@core/models/shipment.model';
import { NAVIGATION } from '@core/navigation/navigation.config';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { HubManifest } from './hub-manifest';
import { HubOperationsService } from './hub-operations.service';

const row = (id: string, over = {}) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status: 'READY_FOR_MANIFEST', actualWeight: 2, ...over });
const open = { id: 'm1', manifestNumber: 'M-1', bookingBranchId: 'h1', deliveryBranchId: 'v1', deliveryMode: 'BRANCH_DELIVERY', status: 'CREATED',
  driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4, shipmentCount: 1, totalWeight: 2, totalPackages: 1 } as Manifest;

describe('HubManifest', () => {
  const branch = signal<string | null>('h1');
  const notify = { success: vi.fn(), error: vi.fn(), info: vi.fn() };
  const manifests = { list: vi.fn(), create: vi.fn(), update: vi.fn(), shipments: vi.fn() };
  const outScan = vi.fn();
  const dispatch = vi.fn();
  const confirm = vi.fn();

  function create() {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal(null), roles: () => ['HUB_MANAGER'], permissions: () => ['VEHICLE_CREATE'] } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => false, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: notify },
        { provide: DialogService, useValue: { confirm } },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'own', vehicleNumber: 'MH12OWN' }, { id: 'hired', vehicleNumber: 'MH12HIR', hired: true }]) } },
        { provide: ShipmentService, useValue: { list: () => of({ content: [row('A1'), row('A2'), row('X1', { nextLocationId: 'b1' })] }), getByTrackingNumber: () => throwError(() => ({})) } },
        { provide: ManifestService, useValue: manifests },
        { provide: ShipmentMovementService, useValue: { dispatch } },
        { provide: HubOperationsService, useValue: { outScan } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([
          { id: 'h1', branchName: 'Pune Hub', branchCode: 'H1', branchType: 'HUB' }, { id: 'h2', branchName: 'Mumbai Hub', branchCode: 'H2', branchType: 'HUB' },
          { id: 'b1', branchName: 'Nagpur', branchCode: 'B1', branchType: 'BRANCH' }, { id: 'v1', branchName: 'Vendor', branchCode: 'V1', branchType: 'PICKUP_DELIVERY_PARTNER' }]) } }
      ]
    });
    const f = TestBed.createComponent(HubManifest);
    f.detectChanges();
    return f;
  }
  type Page = ReturnType<typeof create>['componentInstance'];
  const scan = (p: Page, text: string) => { p.scanControl.setValue(text); p.onScanEnter(); };
  const trip = { driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'own' };

  beforeEach(() => {
    vi.clearAllMocks();
    branch.set('h1');
    manifests.list.mockReturnValue(of({ content: [open] }));
    manifests.create.mockReturnValue(of(open));
    manifests.update.mockReturnValue(of(open));
    manifests.shipments.mockReturnValue(of([row('M1', { status: 'MANIFEST_CREATED', nextLocationId: 'v1', deliveryBranchId: 'v1' })]));
    outScan.mockReturnValue(of([]));
    dispatch.mockReturnValue(of({}));
    confirm.mockReturnValue(of(true));
  });

  it('ticks a scanned shipment, moves it to the top and filters on a partial number', () => {
    const p = create().componentInstance;
    p.scanControl.setValue('a');
    expect(p.visible().map((s) => s.id)).toEqual(['A1', 'A2']);
    scan(p, 'T-A2');
    expect(p.shipments()[0].id).toBe('A2');
    expect([...p.selectedIds()]).toEqual(['A2']);
  });

  it('needs a branch or a vendor, and keeps only the last one chosen', () => {
    const f = create();
    const p = f.componentInstance;
    scan(p, 'A1');
    p.form.patchValue(trip);
    p.save();
    expect(manifests.create).not.toHaveBeenCalled();
    expect(p.needDestination()).toBe(true);
    p.form.get('branchId')!.setValue('b1');
    p.form.get('vendorId')!.setValue('v1');
    expect(p.form.value.branchId).toBeNull();
    f.detectChanges();
    expect((f.nativeElement.querySelector('input[placeholder="Select branch"]') as HTMLInputElement).value).toBe('');
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ bookingBranchId: 'h1', deliveryBranchId: 'v1', shipmentIds: ['A1'], hubTransfer: false, ...trip }));
    expect(dispatch).not.toHaveBeenCalled();
  });

  it('needs driver and vehicle, and sends to another hub as a hub transfer', () => {
    const p = create().componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('h2');
    p.save();
    expect(manifests.create).not.toHaveBeenCalled();
    expect(p.needVehicle()).toBe(true);
    p.form.patchValue(trip);
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ deliveryBranchId: 'h2', hubTransfer: true }));
  });

  it('stops a shipment whose next stop is elsewhere', () => {
    const p = create().componentInstance;
    scan(p, 'X1');
    p.form.patchValue({ ...trip, vendorId: 'v1' });
    p.save();
    expect(p.wrongLaneText()).toBe('X1');
    expect(manifests.create).not.toHaveBeenCalled();
  });

  it('edits a card in the same panel and saves the whole manifest', () => {
    const p = create().componentInstance;
    p.edit(open);
    expect(p.form.value).toEqual({ branchId: null, vendorId: 'v1', driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500 });
    expect([...p.selectedIds()]).toEqual(['M1']);
    p.form.get('branchId')!.setValue('b1');
    expect(p.wrongLane()).toEqual([]);
    scan(p, 'A1');
    p.save();
    expect(manifests.update).toHaveBeenCalledWith('m1', { deliveryBranchId: 'b1', shipmentIds: ['M1', 'A1'], driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4 });
    expect(p.editing()).toBeNull();
  });

  it('dispatches with the saved driver and vehicle, out-scanning first', () => {
    const p = create().componentInstance;
    p.dispatch(open);
    expect(outScan).toHaveBeenCalledWith({ manifestId: 'm1', hubBranchId: 'h1', trackingNumbers: ['T-M1'] });
    expect(dispatch).toHaveBeenCalledWith({ manifestId: 'm1', vehicleId: 'hired', driverName: 'Ravi', driverMobile: '9876543210', hireCharge: 500 });
    expect(outScan.mock.invocationCallOrder[0]).toBeLessThan(dispatch.mock.invocationCallOrder[0]);
    expect(p.manifests()).toEqual([]);
  });

  it('does nothing when the dispatch is not confirmed, and opens a card that has no driver yet', () => {
    const p = create().componentInstance;
    confirm.mockReturnValue(of(false));
    p.dispatch(open);
    expect(outScan).not.toHaveBeenCalled();
    expect(p.dispatchingId()).toBeNull();
    p.dispatch({ ...open, driverName: null });
    expect(p.editing()?.id).toBe('m1');
  });

  it('shows nothing to pick when the branch is not a hub', () => {
    branch.set('b1');
    const f = create();
    expect(f.nativeElement.textContent).toContain('This page is for hubs');
    expect(manifests.list).not.toHaveBeenCalled();
  });

  it('is in the menu for hub logins only', () => {
    const leaf = NAVIGATION.find((n) => n.id === 'hub-operations')!.children!.find((c) => c.id === 'hub-load-sheet')!;
    expect(leaf.roles).toEqual(['HUB_MANAGER']);
  });
});
