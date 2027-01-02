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
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { HubManifest } from './hub-manifest';

const row = (id: string, over = {}) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status: 'READY_FOR_MANIFEST', actualWeight: 2, ...over });
const open = { id: 'm1', manifestNumber: 'M-1', bookingBranchId: 'h1', deliveryBranchId: 'v1', deliveryMode: 'BRANCH_DELIVERY', status: 'CREATED',
  driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4, shipmentCount: 1, totalWeight: 2, totalPackages: 1 } as Manifest;

describe('HubManifest', () => {
  const branch = signal<string | null>('h1');
  const notify = { success: vi.fn(), error: vi.fn(), info: vi.fn() };
  const manifests = { get: vi.fn(), create: vi.fn(), update: vi.fn(), shipments: vi.fn(), ewayBillWarnings: vi.fn() };
  const dispatch = vi.fn();
  const confirm = vi.fn();
  const createHired = vi.fn();
  const navigate = vi.fn();
  const list = vi.fn();
  let query: Record<string, string> = {};
  const defaultStock = () => [row('A1', { bookingBranchId: 'b1' }), row('A2', { bookingBranchId: 'v1' }),
    row('X1', { nextLocationId: 'b1', bookingBranchId: 'b1' }), row('P3', { numberOfPackages: 3, bookingBranchId: 'b1' })];
  let stock: ReturnType<typeof row>[] = defaultStock();

  function create() {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal(null), roles: () => ['HUB_MANAGER'], permissions: () => ['VEHICLE_CREATE'] } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => false, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: notify },
        { provide: Router, useValue: { navigate } },
        { provide: ActivatedRoute, useValue: { snapshot: { get queryParamMap() { return convertToParamMap(query); } } } },
        { provide: VehicleService, useValue: { createHired, list: () => of([{ id: 'own', vehicleNumber: 'MH12OWN' }, { id: 'hired', vehicleNumber: 'MH12HIR', hired: true }]) } },
        { provide: ShipmentMovementService, useValue: { dispatch } },
        { provide: DialogService, useValue: { confirm } },
        { provide: ShipmentService, useValue: { list, getByTrackingNumber: () => throwError(() => ({})) } },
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
  const fillTrip = (p: Page, over = {}) => p.dispatchForm.patchValue({ driverName: ' Ravi ', driverMobile: '9876543210', vehicleId: 'own', ...over });

  beforeEach(() => {
    vi.clearAllMocks();
    branch.set('h1');
    query = {};
    stock = defaultStock();
    list.mockImplementation(() => of({ content: stock }));
    manifests.get.mockReturnValue(of(open));
    manifests.create.mockReturnValue(of(open));
    manifests.update.mockReturnValue(of(open));
    manifests.shipments.mockReturnValue(of([row('M1', { status: 'MANIFEST_CREATED', nextLocationId: 'v1', deliveryBranchId: 'v1' })]));
    manifests.ewayBillWarnings.mockReturnValue(of([]));
    dispatch.mockReturnValue(of({ manifestId: 'm1', manifestNumber: 'M-1', status: 'DISPATCHED', vehicleId: 'own', shipmentCount: 1 }));
    confirm.mockReturnValue(of(true));
    createHired.mockReturnValue(of({ id: 'new', vehicleNumber: 'MH14NEW', hired: true }));
  });

  it('ticks a scanned shipment, moves it to the top and filters on a partial number', () => {
    const p = create().componentInstance;
    p.scanControl.setValue('a');
    expect(p.visible().map((s) => s.id)).toEqual(['A1', 'A2']);
    scan(p, 'T-A2');
    expect(p.shipments()[0].id).toBe('A2');
    expect([...p.selectedIds()]).toEqual(['A2']);
  });

  it('adds a shipment of several parcels only once every package label is scanned', () => {
    const p = create().componentInstance;
    scan(p, 'T-P3-001');
    scan(p, 'T-P3-003');
    expect(p.selectedIds().has('P3')).toBe(false);
    expect(p.progress(p.shipments().find((s) => s.id === 'P3')!)).toBe('2/3');
    scan(p, 'T-P3-002');
    expect([...p.selectedIds()]).toEqual(['P3']);
    expect(p.shipments()[0].id).toBe('P3');
  });

  it('asks for the package labels when a parcel shipment number is scanned', () => {
    const p = create().componentInstance;
    scan(p, 'P3');
    expect(p.selectedIds().size).toBe(0);
    expect(notify.error).toHaveBeenCalledWith(expect.stringContaining('package label'));
  });

  it('does not add a shipment by clicking, but a click takes one off again', () => {
    const p = create().componentInstance;
    const p3 = () => p.shipments().find((s) => s.id === 'P3')!;
    p.toggleOne(p3());
    expect(p.selectedIds().size).toBe(0);
    ['001', '002', '003'].forEach((n) => scan(p, `T-P3-${n}`));
    p.toggleOne(p3());
    expect(p.selectedIds().size).toBe(0);
    expect(p.progress(p3())).toBe('0/3');
  });

  it('needs a branch or a vendor, and keeps only the last one chosen', () => {
    const f = create();
    const p = f.componentInstance;
    scan(p, 'A1');
    p.save();
    expect(manifests.create).not.toHaveBeenCalled();
    expect(p.needDestination()).toBe(true);
    p.form.get('branchId')!.setValue('v1');
    f.detectChanges();
    // One Send To list holds hubs, CPs, branches and vendors, each tagged.
    expect(p.destinationOptions().map((o) => o.label)).toEqual(expect.arrayContaining([expect.stringMatching(/· Vendor$/), expect.stringMatching(/· Branch$/)]));
    fillTrip(p);
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ bookingBranchId: 'h1', deliveryBranchId: 'v1', shipmentIds: ['A1'], hubTransfer: false }));
    expect(navigate).not.toHaveBeenCalled();
  });

  it('Create & Dispatch needs driver name, contact no. and vehicle on the create screen', () => {
    const f = create();
    const p = f.componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('h2');
    f.detectChanges();
    expect(p.submitLabel()).toBe('Create & Dispatch (1)');
    const text = f.nativeElement.textContent;
    expect(text).toContain('Driver name');
    expect(text).toContain('Driver contact no.');
    expect(text).toContain('Fuel');
    expect(text).toContain('Toll');
    expect(text).toContain('Departure');
    p.save();
    expect(manifests.create).not.toHaveBeenCalled();
    expect(p.needVehicle()).toBe(true);
  });

  it('creates the manifest with driver and vehicle, then dispatches it at once with the trip charges', () => {
    manifests.create.mockReturnValue(of({ ...open, vehicleId: 'hired', hireCharge: 700 }));
    const f = create();
    const p = f.componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('h2');
    fillTrip(p, { vehicleId: 'hired' });
    p.dispatchForm.patchValue({ hireCharge: 700, departureTime: '2027-01-02T10:30', fuelCost: 100, driverAdvance: 10, tollAmount: 50, otherAmount: 20 });
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ deliveryBranchId: 'h2', hubTransfer: true,
      driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 700 }));
    expect(manifests.create.mock.calls[0][0].outScannedShipmentIds).toBeUndefined();
    expect(dispatch).toHaveBeenCalledWith({ manifestId: 'm1', vehicleId: 'hired', driverName: 'Ravi', driverMobile: '9876543210',
      departureTime: new Date('2027-01-02T10:30').toISOString(), fuelCost: 100, driverAdvance: 10, tollAmount: 50, otherAmount: 20, hireCharge: 700 });
    expect(manifests.create.mock.invocationCallOrder[0]).toBeLessThan(dispatch.mock.invocationCallOrder[0]);
    expect(notify.success).toHaveBeenCalledWith('Manifest M-1 created and dispatched.');
    expect(p.result()?.manifestNumber).toBe('M-1');
    f.detectChanges();
    const print = [...f.nativeElement.querySelectorAll('button')].find((b: HTMLButtonElement) => b.textContent!.includes('Print'));
    expect(print).toBeTruthy();
    p.printResult();
    expect(navigate).toHaveBeenCalledWith(['/hub-operations/dispatch'], { queryParams: { manifestNumber: 'M-1' } });
  });

  it('sends no hire charge for a company vehicle', () => {
    const p = create().componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('b1');
    fillTrip(p, { vehicleId: 'own', hireCharge: 900 });
    p.save();
    expect(manifests.create.mock.calls[0][0].hireCharge).toBeNull();
    expect(dispatch.mock.calls[0][0].hireCharge).toBeNull();
  });

  it('leaves the manifest in Created when the dispatch fails, and says where to finish it', () => {
    dispatch.mockReturnValue(throwError(() => ({ error: { message: 'Vehicle is not active.' } })));
    const p = create().componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('b1');
    fillTrip(p);
    const loads = list.mock.calls.length;
    p.save();
    expect(manifests.create).toHaveBeenCalledTimes(1);
    expect(notify.error).toHaveBeenCalledWith(expect.stringContaining('M-1'));
    expect(notify.error).toHaveBeenCalledWith(expect.stringContaining('Vehicle is not active.'));
    expect(notify.error).toHaveBeenCalledWith(expect.stringContaining('Manifest Dispatch'));
    expect(p.result()).toBeNull();
    expect(p.saving()).toBe(false);
    expect(list.mock.calls.length).toBeGreaterThan(loads);
  });

  it('stops after creating when the E-Way Bill question is answered No', () => {
    manifests.ewayBillWarnings.mockReturnValue(of([{ shipmentNumber: 'A1', reason: 'E-Way Bill has expired' }]));
    confirm.mockReturnValue(of(false));
    const p = create().componentInstance;
    scan(p, 'A1');
    p.form.get('branchId')!.setValue('b1');
    fillTrip(p);
    p.save();
    expect(manifests.ewayBillWarnings).toHaveBeenCalledWith('m1');
    expect(dispatch).not.toHaveBeenCalled();
    expect(notify.info).toHaveBeenCalledWith(expect.stringContaining('Manifest Dispatch'));
    expect(p.saving()).toBe(false);
  });

  it('adds a hired vehicle on the create screen and selects it with its charge', () => {
    const p = create().componentInstance;
    p.addingVehicle.set(true);
    p.newVehicleNumber.setValue('mh14 new');
    p.newVehicleCharge.setValue(650);
    p.saveNewVehicle();
    expect(createHired).toHaveBeenCalledWith('MH14NEW', 'OTHER', null);
    expect(p.dispatchForm.value.vehicleId).toBe('new');
    expect(p.dispatchForm.value.hireCharge).toBe(650);
  });

  it('stops a shipment whose next stop is elsewhere', () => {
    const p = create().componentInstance;
    scan(p, 'X1');
    p.form.patchValue({ branchId: 'v1' });
    p.save();
    expect(p.wrongLaneText()).toBe('X1');
    expect(manifests.create).not.toHaveBeenCalled();
  });

  it('edits a card in the same panel and keeps its driver and vehicle', () => {
    const p = create().componentInstance;
    p.edit(open);
    expect(p.form.value).toEqual({ branchId: 'v1' });
    expect([...p.selectedIds()]).toEqual(['M1']);
    p.form.get('branchId')!.setValue('b1');
    expect(p.wrongLane()).toEqual([]);
    scan(p, 'A1');
    p.save();
    expect(manifests.update).toHaveBeenCalledWith('m1', { deliveryBranchId: 'b1', shipmentIds: ['M1', 'A1'], driverName: 'Ravi', driverMobile: '9876543210', vehicleId: 'hired', hireCharge: 500, version: 4 });
    expect(p.editing()).toBeNull();
    expect(dispatch).not.toHaveBeenCalled();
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

  it('filters the waiting shipments by the branch they were booked at', () => {
    const p = create().componentInstance;
    expect(p.fromOptions().map((o) => o.value)).toEqual(['b1', 'v1']);
    p.fromBranchControl.setValue('v1');
    expect(p.visible().map((s) => s.id)).toEqual(['A2']);
    p.fromBranchControl.setValue(null);
    expect(p.visible().length).toBe(4);
  });

  it('shows 20 rows, then 20 more on Show more, and starts over when the search changes', () => {
    stock = Array.from({ length: 45 }, (_, i) => row(`S${i}`, { bookingBranchId: 'b1' }));
    const f = create();
    const rows = () => f.nativeElement.querySelectorAll('tbody tr').length;
    expect(rows()).toBe(20);
    expect(f.nativeElement.textContent).toContain('Showing 20 of 45');
    f.componentInstance.showMore();
    f.detectChanges();
    expect(rows()).toBe(40);
    f.componentInstance.scanControl.setValue('S');
    f.detectChanges();
    expect(rows()).toBe(20);
  });

  it('shows the row the arrow keys move to, even past the first 20', () => {
    stock = Array.from({ length: 45 }, (_, i) => row(`S${i}`, { bookingBranchId: 'b1' }));
    const f = create();
    f.componentInstance.scanControl.setValue('S');
    f.componentInstance.moveActive(-1);
    f.detectChanges();
    expect(f.nativeElement.querySelectorAll('tbody tr').length).toBe(45);
    expect(f.nativeElement.querySelector('tbody tr.active').textContent).toContain('S44');
  });

  it('keeps parcels still at the customer off the normal stock list', () => {
    create();
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ currentLocationId: 'h1', awaitingPickup: false }));
  });

  it('Pickup to my hub loads the awaiting parcels and fixes the destination to this hub', () => {
    stock = [row('C1', { status: 'BOOKED', bookingBranchId: 'h1', deliveryBranchId: 'b1' })];
    const f = create();
    const p = f.componentInstance;
    [...f.nativeElement.querySelectorAll('button')].find((b: HTMLButtonElement) => b.textContent!.trim() === 'Pickup to my hub').click();
    f.detectChanges();
    // Held at the hub: its own customer bookings and those booked on behalf of a branch.
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ awaitingPickup: true, status: 'BOOKED', currentLocationId: 'h1' }));
    expect(list.mock.lastCall![0].bookingBranchId).toBeUndefined();
    const text = f.nativeElement.textContent;
    expect(text).toContain('Pune Hub');
    expect(text).toContain('Driver name');
    expect(text).not.toContain('Delivery Vendor');
    expect(text).not.toContain('Next stop');
    scan(p, 'T-C1');
    expect(p.wrongLane()).toEqual([]);
    p.save();
    expect(manifests.create).toHaveBeenCalledWith({ bookingBranchId: 'h1', deliveryBranchId: 'h1', shipmentIds: ['C1'],
      deliveryMode: 'BRANCH_DELIVERY', hubTransfer: false, pickupToHub: true });
    expect(notify.success).toHaveBeenCalledWith('Pickup manifest M-1 created and dispatched. Receive it at Manifest Receive.');
    expect(dispatch).not.toHaveBeenCalled();
  });

  it('sends the pickup vehicle and driver only when filled, and rejects a bad mobile', () => {
    stock = [row('C1', { status: 'BOOKED', bookingBranchId: 'h1' })];
    const p = create().componentInstance;
    p.setPickup(true);
    scan(p, 'T-C1');
    p.pickupForm.patchValue({ driverMobile: 'abc' });
    p.save();
    expect(manifests.create).not.toHaveBeenCalled();
    p.pickupForm.patchValue({ vehicleId: 'own', driverName: ' Ravi ', driverMobile: '9876543210' });
    p.save();
    expect(manifests.create).toHaveBeenCalledWith(expect.objectContaining({ vehicleId: 'own', driverName: 'Ravi', driverMobile: '9876543210' }));
  });

  it('drops the picked parcels and driver when the manifest type changes', () => {
    const p = create().componentInstance;
    scan(p, 'A1');
    p.setPickup(true);
    expect(p.selectedIds().size).toBe(0);
    p.pickupForm.patchValue({ driverName: 'Ravi' });
    p.setPickup(false);
    expect(p.pickupForm.value.driverName).toBeNull();
    expect(list).toHaveBeenLastCalledWith(expect.objectContaining({ awaitingPickup: false }));
  });

  it('clears the From branch filter when the manifest type changes', () => {
    const p = create().componentInstance;
    p.fromBranchControl.setValue('b1');
    stock = [row('C1', { status: 'BOOKED', bookingBranchId: 'h1' })];
    p.setPickup(true);
    expect(p.fromBranchControl.value).toBeNull();
    expect(p.visible().map((s) => s.id)).toEqual(['C1']);
  });
});
