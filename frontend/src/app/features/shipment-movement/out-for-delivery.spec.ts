import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Subject, of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { OutForDelivery } from './out-for-delivery';
import { ShipmentMovementService } from './shipment-movement.service';

const row = (id: string, over = {}) => ({
  id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', receiverContact: '1', status: 'IN_SCAN',
  deliveryBranchId: 'b1', paymentModeId: 'paid', netAmount: 100, ...over
});
const own = row('OWN1', { paymentModeId: 'topay', netAmount: 850, numberOfPackages: 3, actualWeight: 12.5, chargeableWeight: 20 });
const ownPaid = row('OWN2', { actualWeight: 0.2 });
const direct = row('DIR1', { deliveryBranchId: null, paymentModeId: 'topay', netAmount: 50 });
const hub = row('HUB1', { deliveryBranchId: null, status: 'READY_FOR_MANIFEST' });

const bookedLocal = row('LOC1', { deliveryBranchId: null, status: 'BOOKED', bookingBranchId: 'h1', fromCity: 'Pune', toCity: 'Kothrud, Pune' });
const bookedAway = row('AWY1', { deliveryBranchId: null, status: 'BOOKED', bookingBranchId: 'h1', fromCity: 'Pune', toCity: 'Fort, Mumbai' });

type Query = { deliveryBranchId?: string; currentLocationId?: string; status?: string };

describe('OutForDelivery (Generate DRS)', () => {
  const list = vi.fn();
  const outForDelivery = vi.fn();
  const createHired = vi.fn();
  const roles = signal<string[]>(['COMPANY_ADMIN']);
  const branch = signal<string | null>('b1');

  function create() {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { user: signal(null), roles, permissions: () => [], companyName: () => '', companyLogo: () => null } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => false, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn(), info: vi.fn() } },
        { provide: CompanyProfileService, useValue: { get: () => of(null) } },
        { provide: VehicleService, useValue: { list: () => of([{ id: 'own', vehicleNumber: 'MH12OWN' }, { id: 'h', vehicleNumber: 'MH12HIR', hired: true }]), createHired } },
        { provide: PrintLogService, useValue: { printWindow: vi.fn() } },
        { provide: ShipmentService, useValue: { list } },
        { provide: ShipmentMovementService, useValue: { userOptions: () => of([]), outForDelivery } },
        { provide: MasterDataService, useValue: {
          options: () => of([{ value: 'topay', label: 'To Pay' }, { value: 'paid', label: 'Paid' }]),
          list: () => of({ content: [{ id: 'topay', collectAtDelivery: true }, { id: 'paid', collectAtDelivery: false }] }),
          branchDirectory: () => of([
            { id: 'b1', branchName: 'Pune', branchCode: 'PUN', branchType: 'BRANCH' },
            { id: 'h1', branchName: 'Pune Hub', branchCode: 'HB', branchType: 'HUB' }])
        } }
      ]
    });
    const f = TestBed.createComponent(OutForDelivery);
    f.detectChanges();
    return f;
  }
  const ids = (f: ReturnType<typeof create>) => f.componentInstance.shipments().map((s) => s.id);
  const tickAll = (f: ReturnType<typeof create>) => f.componentInstance.toggleAll({ target: { checked: true } } as unknown as Event);

  beforeEach(() => {
    branch.set('b1');
    outForDelivery.mockReset();
    createHired.mockReset();
    roles.set(['COMPANY_ADMIN']);
    list.mockReset().mockImplementation((q: Query) =>
      of({ content: q.status === 'BOOKED' ? [bookedLocal, bookedAway] : q.deliveryBranchId ? [own, ownPaid] : q.currentLocationId ? [hub] : [direct] }));
  });

  it('lists branch and Direct shipments together, tagging only the Direct ones', () => {
    const f = create();
    expect(ids(f)).toEqual(['OWN1', 'OWN2', 'DIR1']);
    const tags = [...f.nativeElement.querySelectorAll('tbody tr')].map((r: Element) => !!r.querySelector('.tag'));
    expect(tags).toEqual([false, false, true]);
    expect(f.nativeElement.textContent).not.toContain('Hub Shipments');
  });

  it('shows quantity and actual (not chargeable) weight', () => {
    const cells = [...create().nativeElement.querySelectorAll('tbody tr:first-child td')].map((c) => (c as HTMLElement).textContent?.trim());
    expect(cells).toContain('3');
    expect(cells).toContain('12.5 kg');
  });

  it("adds a hub's own received stock when the branch is a hub", () => {
    branch.set('h1');
    expect(ids(create())).toContain('HUB1');
  });

  it('lists parcels booked at the hub for its own city; others go on by scan', () => {
    branch.set('h1');
    const f = create();
    expect(ids(f)).toContain('LOC1');
    expect(ids(f)).not.toContain('AWY1');
    f.componentInstance.scanControl.setValue('AWY1');
    f.componentInstance.onScanEnter();
    expect(f.componentInstance.selectedIds().has('AWY1')).toBe(true);
  });

  it('asks for booked parcels only at a hub, and only those not waiting at the customer', () => {
    create();
    expect(list.mock.calls.some(([q]) => q.status === 'BOOKED')).toBe(false);
    TestBed.resetTestingModule();
    branch.set('h1');
    create();
    expect(list).toHaveBeenCalledWith(expect.objectContaining({
      status: 'BOOKED', currentLocationId: 'h1', unassignedDeliveryBranch: true, awaitingPickup: false }));
    // Held at the hub, whoever it was booked for: a hub's "Book on behalf of" parcels count too.
    const booked = list.mock.calls.map(([q]) => q).find((q) => q.status === 'BOOKED');
    expect(booked.bookingBranchId).toBeUndefined();
  });

  it('shows Direct shipments to a user with no branch', () => {
    branch.set(null);
    const f = create();
    expect(ids(f)).toEqual(['DIR1']);
    tickAll(f);
    expect([...f.componentInstance.selectedIds()]).toEqual(['DIR1']);
  });

  it('select all leaves Direct shipments out when the branch has its own', () => {
    const f = create();
    tickAll(f);
    expect([...f.componentInstance.selectedIds()]).toEqual(['OWN1', 'OWN2']);
    expect(f.componentInstance.allSelected()).toBe(true);
  });

  it('totals the actual weight of ticked shipments, and shows no total when one is missing', () => {
    const f = create();
    const c = f.componentInstance;
    expect(c.totalWeight()).toBe('0 kg');
    tickAll(f);
    f.detectChanges();
    expect(c.totalWeight()).toBe('12.7 kg');
    const panel = f.nativeElement.querySelector('.nextbar').textContent;
    expect(panel).toContain('12.7 kg');
    expect(panel).not.toContain('cash to collect');
    c.toggleOne('DIR1');
    expect(c.totalWeight()).toBe('—');
  });

  it('a row click ticks once, and so does its checkbox', () => {
    const f = create();
    const first = f.nativeElement.querySelector('tbody tr') as HTMLElement;
    first.click();
    expect(f.componentInstance.isSelected('OWN1')).toBe(true);
    f.detectChanges();
    (first.querySelector('input') as HTMLElement).click();
    expect(f.componentInstance.isSelected('OWN1')).toBe(false);
  });

  it('a scanned shipment moves to the top, ticked; scanning it again keeps it ticked', () => {
    const f = create();
    const c = f.componentInstance;
    const scan = (no: string) => { c.scanControl.setValue(no); c.onScanEnter(); };
    scan('OWN2');
    scan('T-DIR1');
    expect(ids(f)).toEqual(['DIR1', 'OWN2', 'OWN1']);
    scan('OWN2');
    expect(ids(f)).toEqual(['OWN2', 'DIR1', 'OWN1']);
    expect([...c.selectedIds()].sort()).toEqual(['DIR1', 'OWN2']);
    f.detectChanges();
    const boxes = [...f.nativeElement.querySelectorAll('tbody input')].map((i) => (i as HTMLInputElement).checked);
    expect(boxes).toEqual([true, true, false]);
  });

  it('a package label, with the shipment no. or the AWB, ticks its shipment', () => {
    const c = create().componentInstance;
    for (const label of ['OWN1-002', 'T-OWN2-001']) { c.scanControl.setValue(label); c.onScanEnter(); }
    expect([...c.selectedIds()].sort()).toEqual(['OWN1', 'OWN2']);
  });

  it('typing part of a number shows only matching rows; ticking one adds it and clears the box', () => {
    const f = create();
    const c = f.componentInstance;
    const shown = () => [...f.nativeElement.querySelectorAll('tbody strong')].map((e) => (e as HTMLElement).textContent).filter((t) => /\d$/.test(t ?? '') && !t?.startsWith('₹'));
    c.scanControl.setValue('wn2');
    f.detectChanges();
    expect(shown()).toEqual(['OWN2']);
    (f.nativeElement.querySelector('tbody input') as HTMLElement).click();
    f.detectChanges();
    expect(c.isSelected('OWN2')).toBe(true);
    expect(c.scanControl.value).toBe('');
    expect(shown()).toEqual(['OWN2', 'OWN1', 'DIR1']);
  });

  it('Enter with several matches adds nothing; an arrow key then Enter adds the highlighted one', () => {
    const c = create().componentInstance;
    c.scanControl.setValue('OWN');
    c.onScanEnter();
    expect(c.selectedIds().size).toBe(0);
    c.moveActive(1);
    c.moveActive(1);
    c.onScanEnter();
    expect([...c.selectedIds()]).toEqual(['OWN2']);
  });

  it('select all never touches rows hidden by the filter', () => {
    const f = create();
    const c = f.componentInstance;
    c.toggleOne('OWN1');
    c.scanControl.setValue('OWN2');
    tickAll(f);
    expect([...c.selectedIds()]).toEqual(['OWN1', 'OWN2']);
    c.toggleAll({ target: { checked: false } } as unknown as Event);
    expect([...c.selectedIds()]).toEqual(['OWN1']);
  });

  it('keeps the rest of the list and warns when one part fails', () => {
    list.mockImplementation((q: Query) => q.deliveryBranchId ? of({ content: [own] }) : throwError(() => new Error('x')));
    const f = create();
    expect(ids(f)).toEqual(['OWN1']);
    expect(f.nativeElement.textContent).toContain('Some shipments could not be loaded');
  });

  it('ignores a slow reply from an earlier load', () => {
    const f = create();
    const slow = new Subject<unknown>();
    list.mockReturnValue(slow);
    f.componentInstance.load();
    list.mockReturnValue(of({ content: [direct] }));
    branch.set(null);
    f.componentInstance.load();
    slow.next({ content: [own] });
    slow.complete();
    expect(ids(f)).toEqual(['DIR1']);
  });

  it('adds a missing vehicle, selects it and sends its charge with the DRS', () => {
    const f = create();
    const c = f.componentInstance;
    createHired.mockReturnValue(of({ id: 'new', vehicleNumber: 'MH12AB1234', hired: true }));
    outForDelivery.mockReturnValue(of({ drsNumber: 'D', successCount: 0, failureCount: 0, results: [] }));
    c.addingVehicle.set(true);
    c.saveNewVehicle();
    expect(createHired).not.toHaveBeenCalled();
    c.newVehicleNumber.setValue('mh12 ab 1234');
    c.newVehicleCharge.setValue(500);
    c.newVehicleNote.setValue(' Tempo ');
    c.saveNewVehicle();
    expect(createHired).toHaveBeenCalledWith('MH12AB1234', 'OTHER', 'Tempo');
    expect(c.addingVehicle()).toBe(false);
    c.toggleOne('OWN1');
    c.form.patchValue({ deliveryPersonName: 'Ravi', deliveryPersonMobile: '9000000001' });
    c.assign();
    expect(outForDelivery).toHaveBeenCalledWith(expect.objectContaining({ vehicleId: 'new', hireCharge: 500 }));
  });

  it('drops the charge when another vehicle is picked', () => {
    const c = create().componentInstance;
    c.form.get('vehicleId')!.setValue('h');
    c.form.get('hireCharge')!.setValue(500);
    c.form.get('vehicleId')!.setValue('own');
    expect(c.form.value.hireCharge).toBeNull();
  });

  const toDetails = (f: ReturnType<typeof create>) => {
    f.componentInstance.toggleOne('OWN1');
    f.detectChanges();
    (f.nativeElement.querySelector('.nextbar button') as HTMLButtonElement).click();
    f.detectChanges();
    return f;
  };

  it('starts on the shipment list: no driver form, and no Next bar until a shipment is ticked', () => {
    const f = create();
    expect(f.nativeElement.querySelector('.panel')).toBeNull();
    expect(f.nativeElement.querySelector('.nextbar')).toBeNull();
    f.componentInstance.toggleOne('OWN1');
    f.detectChanges();
    const bar = f.nativeElement.querySelector('.nextbar') as HTMLElement;
    expect(bar.textContent).toContain('1 shipment');
    expect(bar.textContent).toContain('Next: driver details');
  });

  it('Next shows the driver form in place of the list; Back returns with the ticks kept', () => {
    const f = toDetails(create());
    expect(f.nativeElement.querySelector('.list')).toBeNull();
    const panel = f.nativeElement.querySelector('.panel') as HTMLElement;
    expect(panel.textContent).toContain('Driver name');
    expect(panel.textContent).toContain('Generate DRS (1)');
    (panel.querySelector('.back') as HTMLButtonElement).click();
    f.detectChanges();
    expect(f.nativeElement.querySelector('.panel')).toBeNull();
    expect(f.componentInstance.isSelected('OWN1')).toBe(true);
  });

  it('offers Add vehicle only to users the backend lets add one', () => {
    expect(toDetails(create()).nativeElement.textContent).toContain('Add vehicle');
    TestBed.resetTestingModule();
    roles.set(['DELIVERY_OPERATOR']);
    expect(toDetails(create()).nativeElement.textContent).not.toContain('Add vehicle');
  });

  it('shows the result in the panel, then clears the driver for the next DRS', () => {
    const f = create();
    const c = f.componentInstance;
    vi.spyOn(c, 'printDrs').mockImplementation(() => undefined);
    outForDelivery.mockReturnValue(of({
      drsNumber: 'DRS1', successCount: 1, failureCount: 0, results: [{ reference: 'OWN1', success: true, message: null }]
    }));
    c.toggleOne('OWN1');
    c.form.patchValue({ deliveryPersonName: 'Ravi', deliveryPersonMobile: '9000000001' });
    c.assign();
    f.detectChanges();
    const panel = f.nativeElement.querySelector('.panel') as HTMLElement;
    expect(panel.textContent).toContain('DRS generated');
    expect(panel.textContent).toContain('DRS1');
    c.startNext();
    f.detectChanges();
    expect(f.nativeElement.querySelector('.panel')).toBeNull();
    expect(f.nativeElement.querySelector('.list')).not.toBeNull();
    expect(c.form.value.deliveryPersonName).toBeNull();
  });
});
