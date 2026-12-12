import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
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
import { HubManifest } from './hub-manifest';

const row = (id: string, over = {}) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status: 'READY_FOR_MANIFEST', actualWeight: 2, ...over });
const open = { id: 'm1', manifestNumber: 'M-1', bookingBranchId: 'h1', deliveryBranchId: 'v1', deliveryMode: 'BRANCH_DELIVERY', status: 'CREATED',
  driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4, shipmentCount: 1, totalWeight: 2, totalPackages: 1 } as Manifest;

describe('HubManifest', () => {
  const branch = signal<string | null>('h1');
  const notify = { success: vi.fn(), error: vi.fn(), info: vi.fn() };
  const manifests = { get: vi.fn(), create: vi.fn(), update: vi.fn(), shipments: vi.fn() };
  const navigate = vi.fn();
  let query: Record<string, string> = {};

  function create() {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal(null), roles: () => ['HUB_MANAGER'], permissions: () => ['VEHICLE_CREATE'] } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => false, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: notify },
        { provide: Router, useValue: { navigate } },
        { provide: ActivatedRoute, useValue: { snapshot: { get queryParamMap() { return convertToParamMap(query); } } } },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'own', vehicleNumber: 'MH12OWN' }, { id: 'hired', vehicleNumber: 'MH12HIR', hired: true }]) } },
        { provide: ShipmentService, useValue: { list: () => of({ content: [row('A1'), row('A2'), row('X1', { nextLocationId: 'b1' })] }), getByTrackingNumber: () => throwError(() => ({})) } },
        { provide: ManifestService, useValue: manifests },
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
    query = {};
    manifests.get.mockReturnValue(of(open));
    manifests.create.mockReturnValue(of(open));
    manifests.update.mockReturnValue(of(open));
    manifests.shipments.mockReturnValue(of([row('M1', { status: 'MANIFEST_CREATED', nextLocationId: 'v1', deliveryBranchId: 'v1' })]));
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
    p.form.get('branchId')!.setValue('v1');
    f.detectChanges();
    // One Send To list holds hubs, CPs, branches and vendors, each tagged.
    expect(p.destinationOptions().map((o) => o.label)).toEqual(expect.arrayContaining([expect.stringMatching(/· Vendor$/), expect.stringMatching(/· Branch$/)]));
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ bookingBranchId: 'h1', deliveryBranchId: 'v1', shipmentIds: ['A1'], hubTransfer: false, ...trip }));
    expect(navigate).not.toHaveBeenCalled();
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
    p.form.patchValue({ ...trip, branchId: 'v1' });
    p.save();
    expect(p.wrongLaneText()).toBe('X1');
    expect(manifests.create).not.toHaveBeenCalled();
  });

  it('edits a card in the same panel and saves the whole manifest', () => {
    const p = create().componentInstance;
    p.edit(open);
    expect(p.form.value).toEqual({ branchId: 'v1', driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500 });
    expect([...p.selectedIds()]).toEqual(['M1']);
    p.form.get('branchId')!.setValue('b1');
    expect(p.wrongLane()).toEqual([]);
    scan(p, 'A1');
    p.save();
    expect(manifests.update).toHaveBeenCalledWith('m1', { deliveryBranchId: 'b1', shipmentIds: ['M1', 'A1'], driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4 });
    expect(p.editing()).toBeNull();
    expect(navigate).toHaveBeenCalledWith(['/hub-operations/manifest-dispatch'], { queryParams: { select: 'm1' } });
  });

  it('opens the manifest named in ?edit= from Manifest Dispatch, and Cancel goes back there', () => {
    query = { edit: 'm1' };
    const p = create().componentInstance;
    expect(manifests.get).toHaveBeenCalledWith('m1');
    expect(p.editing()?.id).toBe('m1');
    p.cancelEdit();
    expect(navigate).toHaveBeenCalledWith(['/hub-operations/manifest-dispatch'], { queryParams: { select: 'm1' } });
  });

  it('shows nothing to pick when the branch is not a hub', () => {
    branch.set('b1');
    const f = create();
    expect(f.nativeElement.textContent).toContain('This page is for hubs');
    expect(manifests.get).not.toHaveBeenCalled();
  });

  it('is in the menu for hub logins only', () => {
    const leaf = NAVIGATION.find((n) => n.id === 'hub-operations')!.children!.find((c) => c.id === 'hub-load-sheet')!;
    expect(leaf.roles).toEqual(['HUB_MANAGER']);
  });
});
