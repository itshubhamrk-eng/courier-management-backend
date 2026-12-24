import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { Manifest } from '@core/models/shipment.model';
import { NAVIGATION } from '@core/navigation/navigation.config';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { HubManifestDispatch } from './hub-manifest-dispatch';
import { HubOperationsService } from './hub-operations.service';

const base = { bookingBranchId: 'h1', deliveryMode: 'BRANCH_DELIVERY', status: 'CREATED', version: 4, totalWeight: 2, totalPackages: 1 };
const ready = { ...base, id: 'm1', manifestNumber: 'M-1', deliveryBranchId: 'v1', driverName: 'Ravi', driverMobile: '9876543210',
  vehicleId: 'hired', hireCharge: 500, shipmentCount: 1 } as Manifest;
const bare = { ...base, id: 'm2', manifestNumber: 'M-2', deliveryBranchId: 'b1', driverName: null, vehicleId: null, shipmentCount: 2 } as Manifest;
const empty = { ...base, id: 'm3', manifestNumber: 'M-3', deliveryBranchId: 'b1', driverName: 'Ravi', vehicleId: 'own', shipmentCount: 0 } as Manifest;
const item = (id: string) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, status: 'MANIFEST_CREATED', paymentModeId: 'pm', toCity: 'Pune', toDistrict: 'Pune' });

describe('HubManifestDispatch', () => {
  const branch = signal<string | null>('h1');
  const notify = { success: vi.fn(), error: vi.fn(), info: vi.fn() };
  const manifests = { list: vi.fn(), update: vi.fn(), shipments: vi.fn(), delete: vi.fn(), ewayBillWarnings: vi.fn() };
  const outScan = vi.fn();
  const dispatch = vi.fn();
  const confirm = vi.fn();
  const navigate = vi.fn();
  let query: Record<string, string> = {};

  function create() {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal(null), roles: () => ['HUB_MANAGER'], permissions: () => [], companyName: () => 'Co', companyLogo: () => null } },
        { provide: PrintLogService, useValue: { printWindow: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => false, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: notify },
        { provide: DialogService, useValue: { confirm } },
        { provide: Router, useValue: { navigate } },
        { provide: ActivatedRoute, useValue: { snapshot: { get queryParamMap() { return convertToParamMap(query); } } } },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'own', vehicleNumber: 'MH12OWN' }, { id: 'hired', vehicleNumber: 'MH12HIR', hired: true }]) } },
        { provide: ManifestService, useValue: manifests },
        { provide: ShipmentMovementService, useValue: { dispatch } },
        { provide: HubOperationsService, useValue: { outScan } },
        { provide: MasterDataService, useValue: { options: () => of([{ value: 'pm', label: 'To Be Billed' }]), branchDirectory: () => of([
          { id: 'h1', branchName: 'Pune Hub', branchCode: 'H1', branchType: 'HUB' },
          { id: 'b1', branchName: 'Nagpur', branchCode: 'B1', branchType: 'BRANCH' }, { id: 'v1', branchName: 'Vendor', branchCode: 'V1', branchType: 'PICKUP_DELIVERY_PARTNER' }]) } }
      ]
    });
    const f = TestBed.createComponent(HubManifestDispatch);
    f.detectChanges();
    return f;
  }

  beforeEach(() => {
    vi.clearAllMocks();
    branch.set('h1');
    query = {};
    manifests.list.mockReturnValue(of({ content: [ready, bare, empty] }));
    manifests.shipments.mockReturnValue(of([item('S1')]));
    manifests.delete.mockReturnValue(of(undefined));
    manifests.ewayBillWarnings.mockReturnValue(of([]));
    manifests.update.mockImplementation((id: string, body: object) => of({ ...bare, ...body, id }));
    outScan.mockReturnValue(of([]));
    dispatch.mockReturnValue(of({}));
    confirm.mockReturnValue(of(true));
  });

  it('lists the hub\'s manifests by readiness, filtered and searched', () => {
    const p = create().componentInstance;
    expect(p.readiness(ready)).toBe('READY');
    expect(p.readiness(bare)).toBe('NEEDS_DETAILS');
    expect(p.readiness(empty)).toBe('EMPTY');
    expect([p.count('ALL'), p.count('READY'), p.count('NEEDS_DETAILS'), p.count('EMPTY')]).toEqual([3, 1, 1, 1]);
    p.filterBy.set('NEEDS_DETAILS');
    expect(p.visible().map((m) => m.id)).toEqual(['m2']);
    p.filterBy.set('ALL');
    p.searchControl.setValue('vendor');
    expect(p.visible().map((m) => m.id)).toEqual(['m1']);
  });

  it('dispatches a ready manifest with its saved driver and vehicle, out-scanning first', () => {
    const p = create().componentInstance;
    p.openDispatch(ready);
    expect(p.changed()).toBe(false);
    p.dispatch();
    expect(manifests.update).not.toHaveBeenCalled();
    expect(outScan).toHaveBeenCalledWith({ manifestId: 'm1', hubBranchId: 'h1', trackingNumbers: ['T-S1'] });
    expect(dispatch).toHaveBeenCalledWith({ manifestId: 'm1', vehicleId: 'hired', driverName: 'Ravi', driverMobile: '9876543210', hireCharge: 500 });
    expect(outScan.mock.invocationCallOrder[0]).toBeLessThan(dispatch.mock.invocationCallOrder[0]);
    expect(p.manifests().map((m) => m.id)).toEqual(['m2', 'm3']);
    expect(p.openId()).toBeNull();
  });

  it('asks once more when a shipment has no valid E-Way Bill, before anything is changed', () => {
    manifests.ewayBillWarnings.mockReturnValue(of([{ shipmentNumber: 'S1', reason: 'E-Way Bill has expired' }]));
    confirm.mockReturnValueOnce(of(true)).mockReturnValueOnce(of(false));
    const p = create().componentInstance;
    p.openDispatch(ready);
    p.dispatch();
    expect(confirm.mock.calls[1][0].title).toBe('1 shipment has no valid E-Way Bill');
    expect(outScan).not.toHaveBeenCalled();
    expect(dispatch).not.toHaveBeenCalled();
    expect(p.dispatching()).toBe(false);

    confirm.mockReturnValue(of(true));
    p.dispatch();
    expect(dispatch).toHaveBeenCalledTimes(1);
  });

  it('out-scans every package label of a multi-package shipment at dispatch', () => {
    manifests.shipments.mockReturnValue(of([item('S1'), { ...item('S2'), numberOfPackages: 3 }]));
    const p = create().componentInstance;
    p.openDispatch(ready);
    p.dispatch();
    expect(outScan).toHaveBeenCalledWith({ manifestId: 'm1', hubBranchId: 'h1',
      trackingNumbers: ['T-S1', 'T-S2-001', 'T-S2-002', 'T-S2-003'] });
  });

  it('needs driver and vehicle, then saves them onto the manifest before dispatching', () => {
    const p = create().componentInstance;
    p.openDispatch(bare);
    p.dispatch();
    expect(confirm).not.toHaveBeenCalled();
    expect(p.needVehicle()).toBe(true);
    p.form.patchValue({ driverName: 'Asha', driverMobile: '9000000000', vehicleId: 'own' });
    expect(p.changed()).toBe(true);
    p.dispatch();
    expect(manifests.update).toHaveBeenCalledWith('m2', { deliveryBranchId: 'b1', shipmentIds: ['S1'], driverName: 'Asha',
      driverMobile: '9000000000', vehicleId: 'own', hireCharge: null, version: 4, bagCount: null });
    expect(dispatch).toHaveBeenCalledWith(expect.objectContaining({ manifestId: 'm2', vehicleId: 'own', driverName: 'Asha' }));
  });

  it('saves a typed bag count onto the manifest and shows it on the card', () => {
    const f = create();
    const p = f.componentInstance;
    p.openDispatch(ready);
    p.form.patchValue({ bagCount: 3 });
    expect(p.changed()).toBe(true);
    p.saveDetails();
    expect(manifests.update).toHaveBeenCalledWith('m1', expect.objectContaining({ bagCount: 3, driverName: 'Ravi', vehicleId: 'hired' }));
    f.detectChanges();
    expect(f.nativeElement.querySelector('article.mc .sum').textContent).toContain('3 bags');
  });

  it('does nothing when the dispatch is not confirmed', () => {
    const p = create().componentInstance;
    confirm.mockReturnValue(of(false));
    p.openDispatch(ready);
    p.dispatch();
    expect(outScan).not.toHaveBeenCalled();
    expect(p.dispatching()).toBe(false);
  });

  it('shows one card per manifest with its shipments, destination and paymode', () => {
    const f = create();
    const cards = f.nativeElement.querySelectorAll('article.mc');
    expect(cards.length).toBe(3);
    expect(cards[0].textContent).toContain('M-1');
    expect(cards[0].textContent).toContain('To Be Billed');
    expect(cards[0].textContent).toContain('Pune');
  });

  it('offers only Dispatch on each card: no Edit, Print or Delete', () => {
    const f = create();
    const actions = f.nativeElement.querySelector('article.mc .mc__actions') as HTMLElement;
    expect(Array.from(actions.querySelectorAll('button'), (b) => b.textContent!.trim())).toEqual([expect.stringContaining('Dispatch')]);
  });

  it('outlines the manifest named in ?select=', () => {
    query = { select: 'm2' };
    const p = create().componentInstance;
    expect(p.highlightId()).toBe('m2');
  });

  it('shows nothing when the branch is not a hub', () => {
    branch.set('b1');
    const f = create();
    expect(f.nativeElement.textContent).toContain('This page is for hubs');
    expect(manifests.list).not.toHaveBeenCalled();
  });

  it('is in the Hub Operations menu, after Manifest Creation', () => {
    const ids = NAVIGATION.find((n) => n.id === 'hub-operations')!.children!.map((c) => c.id);
    expect(ids.indexOf('hub-manifest-dispatch')).toBe(ids.indexOf('hub-load-sheet') + 1);
  });

  it('filters by To branch and finds a manifest by a shipment or AWB number on it', () => {
    manifests.shipments.mockImplementation((id: string) => of(id === 'm2' ? [item('SHP-77')] : [item('S1')]));
    const f = create();
    const p = f.componentInstance;
    expect(p.toOptions().map((o) => o.value)).toEqual(['v1', 'b1']);
    p.toBranchControl.setValue('b1');
    expect(p.visible().map((m) => m.id)).toEqual(['m2', 'm3']);
    p.toBranchControl.setValue(null);
    p.searchControl.setValue('shp-77');
    expect(p.visible().map((m) => m.id)).toEqual(['m2']);
    p.searchControl.setValue('T-SHP-77');
    expect(p.visible().map((m) => m.id)).toEqual(['m2']);
  });

  it('shows 20 cards, then 20 more on Show more, and starts over when the filter changes', () => {
    const many = Array.from({ length: 45 }, (_, i) => ({ ...bare, id: `x${i}`, manifestNumber: `MX-${i}` } as Manifest));
    manifests.list.mockReturnValue(of({ content: many }));
    const f = create();
    const cards = () => f.nativeElement.querySelectorAll('article.mc').length;
    expect(cards()).toBe(20);
    expect(f.nativeElement.textContent).toContain('Showing 20 of 45');
    f.componentInstance.showMore();
    f.detectChanges();
    expect(cards()).toBe(40);
    f.componentInstance.filterBy.set('READY');
    f.componentInstance.filterBy.set('ALL');
    f.detectChanges();
    expect(cards()).toBe(20);
  });

  it('shows enough cards to reach a ?select= manifest past the first 20', () => {
    const many = Array.from({ length: 45 }, (_, i) => ({ ...bare, id: `x${i}`, manifestNumber: `MX-${i}` } as Manifest));
    manifests.list.mockReturnValue(of({ content: many }));
    query = { select: 'x30' };
    const f = create();
    f.detectChanges();
    expect(f.nativeElement.querySelector('#mf-x30')).not.toBeNull();
  });
});
