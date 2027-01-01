import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { ALL_ROWS } from '@core/models/page.model';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { PodService } from '@core/services/pod.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { Delivery } from './delivery';
import { ShipmentMovementService } from './shipment-movement.service';
import { NotDeliveredService } from './not-delivered/not-delivered.service';

const row = (id: string) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status: 'IN_SCAN' });

describe('Delivery worklist', () => {
  const list = vi.fn((q: { status: string }) => of({ content: q.status === 'IN_SCAN' ? [row('AAA1'), row('BBB2')] : [] }));

  const verify = vi.fn();
  const deliver = vi.fn();
  const error = vi.fn();

  function create(query: Record<string, string> = {}) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(query) } } },
        { provide: AuthService, useValue: { user: signal(null), roles: () => [], permissions: () => [] } },
        { provide: ActingBranchService, useValue: { effectiveId: signal(null), canAct: () => true, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error } },
        { provide: ShipmentService, useValue: { list } },
        { provide: ShipmentMovementService, useValue: { deliver } },
        { provide: PodService, useValue: { verify, getLatest: () => throwError(() => new Error('none')) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]), get: () => of(null) } }
      ]
    });
    const f = TestBed.createComponent(Delivery);
    f.detectChanges();
    return f;
  }

  it('filters the list while typing', () => {
    const f = create();
    expect(f.nativeElement.textContent).toContain('AAA1');
    for (const label of ['BBB2-001', 'bbb']) {
      f.componentInstance.searchControl.setValue(label);
      f.detectChanges();
      expect(f.nativeElement.textContent).not.toContain('AAA1');
      expect(f.nativeElement.textContent).toContain('BBB2');
    }
    f.detectChanges();
    expect(f.nativeElement.textContent).not.toContain('AAA1');
    expect(f.nativeElement.textContent).toContain('BBB2');
  });

  it('loads open work in full and only the latest 100 delivered', () => {
    list.mockClear();
    create();
    const sizes = Object.fromEntries(list.mock.calls.map(([q]) => [q.status, (q as unknown as { size: number }).size]));
    expect(sizes).toMatchObject({ IN_SCAN: ALL_ROWS, OUT_FOR_DELIVERY: ALL_ROWS, DELIVERED: 100 });
  });

  it('opens a linked shipment that is not in the worklist, then returns to Pending Delivery', () => {
    list.mockImplementation((q: { status?: string; search?: string }) =>
      of({ content: q.search ? [{ ...row('ZZZ9'), status: 'OUT_FOR_DELIVERY' }] : [] }) as never);
    const c = create({ trackingNumber: 'T-ZZZ9', from: 'pending' }).componentInstance;
    expect(c.shipment()?.id).toBe('ZZZ9');
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    c.reset();
    expect(navigate).toHaveBeenCalledWith(['/movement/pending-delivery']);
  });

  describe('Mark as Delivered', () => {
    const pending = { verificationStatus: 'PENDING', verificationReasons: [] };
    const photo = new File(['x'], 'pod.jpg');

    function open() {
      const c = create().componentInstance;
      c.selectShipment({ ...row('AAA1'), status: 'OUT_FOR_DELIVERY' } as never);
      c.photo.set(photo);
      return c;
    }
    beforeEach(() => {
      error.mockReset();
      verify.mockReset().mockReturnValue(of(pending));
      deliver.mockReset().mockReturnValue(of({}));
    });

    it('stores the picked photo before delivering', () => {
      open().deliver();
      expect(verify).toHaveBeenCalledWith('AAA1', expect.objectContaining({ photo }));
      expect(deliver).toHaveBeenCalledTimes(1);
      expect(verify.mock.invocationCallOrder[0]).toBeLessThan(deliver.mock.invocationCallOrder[0]);
    });

    it('does not deliver when the photo cannot be stored', () => {
      verify.mockReturnValue(throwError(() => ({ error: { message: 'Too large' } })));
      const c = open();
      c.deliver();
      expect(deliver).not.toHaveBeenCalled();
      expect(error).toHaveBeenCalledWith('Too large');
      expect(c.delivering()).toBe(false);
    });

    it('does not upload again when delivering is retried or the POD was already uploaded', () => {
      deliver.mockReturnValueOnce(throwError(() => ({ error: {} })));
      const c = open();
      c.deliver();
      c.deliver();
      expect(verify).toHaveBeenCalledTimes(1);
      expect(deliver).toHaveBeenCalledTimes(2);
    });
  });
});

describe('Delivery: Not delivered', () => {
  const rows = [
    { ...row('AAA1'), status: 'IN_SCAN' },
    { ...row('BBB2'), status: 'OUT_FOR_DELIVERY' },
    { ...row('CCC3'), status: 'DELIVERED' }
  ];
  const list = vi.fn(() => of({ content: rows }));
  const openNotDelivered = vi.fn();

  function create(roles: string[] | (() => string[]), permissions: string[] = []) {
    const rolesOf = typeof roles === 'function' ? roles : () => roles;
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap({}) } } },
        { provide: AuthService, useValue: { user: signal(null), roles: rolesOf, permissions: () => permissions } },
        { provide: ActingBranchService, useValue: { effectiveId: signal('br-1'), canAct: () => true, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: ShipmentService, useValue: { list } },
        { provide: ShipmentMovementService, useValue: { deliver: vi.fn() } },
        { provide: NotDeliveredService, useValue: { open: openNotDelivered } },
        { provide: PodService, useValue: { verify: vi.fn(), getLatest: () => throwError(() => new Error('none')) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'br-1', name: 'Pune', code: 'PNQ' }]), get: () => of(null) } }
      ]
    });
    const f = TestBed.createComponent(Delivery);
    f.detectChanges();
    return f;
  }
  const buttonsIn = (f: { nativeElement: HTMLElement }, text: string) =>
    Array.from(f.nativeElement.querySelectorAll('tbody tr'))
      .filter((tr) => Array.from(tr.querySelectorAll('button')).some((b) => b.textContent?.includes(text)))
      .map((tr) => tr.querySelectorAll('td')[1].textContent);

  it('shows Not delivered only on DRS (out for delivery) rows', () => {
    const f = create(['BRANCH_MANAGER']);
    expect(buttonsIn(f, 'Not delivered')).toEqual(['BBB2']);
  });

  it('hides it from a user the server would refuse', () => {
    const f = create(['BOOKING_OPERATOR'], ['SHIPMENT_CREATE']);
    expect(buttonsIn(f, 'Not delivered')).toEqual([]);
  });

  it('opens the dialog for that row without opening the delivery form, then refreshes the list', () => {
    openNotDelivered.mockReset().mockReturnValue(of({ attemptNo: 1, outcome: 'RETRY' }));
    const f = create(['DELIVERY_OPERATOR'], ['DELIVERY_UPDATE']);
    list.mockClear();
    const tr = Array.from((f.nativeElement as HTMLElement).querySelectorAll('tbody tr'))
      .find((r) => r.textContent?.includes('BBB2'))!;
    Array.from(tr.querySelectorAll('button')).find((b) => b.textContent?.includes('Not delivered'))!.click();
    expect(openNotDelivered).toHaveBeenCalledWith({ shipmentId: 'BBB2', shipmentNumber: 'BBB2' }, expect.any(Function));
    expect(f.componentInstance.shipment()).toBeNull();
    expect(list).toHaveBeenCalled();
  });

  it('does not refresh when the dialog is cancelled', () => {
    openNotDelivered.mockReset().mockReturnValue(of(undefined));
    const f = create(['COMPANY_ADMIN']);
    list.mockClear();
    const tr = Array.from((f.nativeElement as HTMLElement).querySelectorAll('tbody tr'))
      .find((r) => r.textContent?.includes('BBB2'))!;
    Array.from(tr.querySelectorAll('button')).find((b) => b.textContent?.includes('Not delivered'))!.click();
    expect(list).not.toHaveBeenCalled();
  });

  it('follows a role change after the screen is open', () => {
    const roles = signal(['ACCOUNTS']);
    const f = create(roles);
    expect(buttonsIn(f, 'Not delivered')).toEqual([]);
    roles.set(['BRANCH_MANAGER']);
    f.detectChanges();
    expect(buttonsIn(f, 'Not delivered')).toEqual(['BBB2']);
  });
});
