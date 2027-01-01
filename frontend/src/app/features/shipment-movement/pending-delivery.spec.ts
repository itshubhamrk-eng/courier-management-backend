import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { emptyPage } from '@core/models/page.model';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { PendingDelivery } from './pending-delivery';
import { ShipmentMovementService } from './shipment-movement.service';

const row = (id: string, status: string) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status });

describe('PendingDelivery', () => {
  const branch = signal<string | null>(null);
  const list = vi.fn();
  const navigate = vi.fn();
  const error = vi.fn();

  function create(admin: boolean) {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { hasAnyRole: () => admin } },
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => true, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: { error, success: vi.fn() } },
        { provide: Router, useValue: { navigate } },
        { provide: ShipmentService, useValue: { list } },
        { provide: ShipmentMovementService, useValue: { userOptions: () => of([]) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'h1', branchName: 'Pune Hub', branchCode: 'HB', branchType: 'HUB' }]) } }
      ]
    });
    const f = TestBed.createComponent(PendingDelivery);
    f.detectChanges();
    return f;
  }

  beforeEach(() => {
    branch.set(null);
    navigate.mockReset();
    error.mockReset();
    list.mockReset().mockReturnValue(of({
      ...emptyPage(), totalElements: 2, totalPages: 1, content: [row('AAA1', 'OUT_FOR_DELIVERY'), row('BBB2', 'IN_SCAN')] }));
  });

  it('lists every branch to an admin, then only the picked one', () => {
    const f = create(true);
    expect(list.mock.lastCall![0]).toMatchObject({ pendingDeliveryAt: undefined, status: ['IN_SCAN', 'OUT_FOR_DELIVERY'] });
    expect(f.nativeElement.textContent).toContain('AAA1');
    branch.set('b1');
    f.detectChanges();
    expect(list.mock.lastCall![0]).toMatchObject({ pendingDeliveryAt: 'b1', status: ['IN_SCAN', 'OUT_FOR_DELIVERY'] });
  });

  it("also lists a hub's received parcels, and offers them a DRS", () => {
    branch.set('h1');
    list.mockReturnValue(of({ ...emptyPage(), totalElements: 1, totalPages: 1, content: [row('HUB1', 'READY_FOR_MANIFEST')] }));
    const f = create(true);
    expect(list.mock.lastCall![0]).toMatchObject({
      pendingDeliveryAt: 'h1', status: ['IN_SCAN', 'OUT_FOR_DELIVERY', 'READY_FOR_MANIFEST'] });
    f.detectChanges();
    expect(f.nativeElement.querySelector('tbody .rowbtns').textContent).toContain('DRS');
    f.componentInstance.statusControl.setValue('OUT_FOR_DELIVERY');
    expect(list.mock.lastCall![0]).toMatchObject({ status: ['OUT_FOR_DELIVERY'] });
  });

  it('lists nothing to other users without a branch', () => {
    create(false);
    expect(list).not.toHaveBeenCalled();
  });

  it('opens a DRS shipment for POD from its shipment no, and explains why an In Scan one cannot be opened', () => {
    const rows = create(true).nativeElement.querySelectorAll('tbody tr');
    rows[0].querySelectorAll('td')[2].click();              // receiver cell: rows do not navigate
    expect(navigate).not.toHaveBeenCalled();
    rows[1].querySelector('a.link').click();
    expect(navigate).not.toHaveBeenCalled();
    expect(error).toHaveBeenCalledWith(expect.stringContaining('not on a DRS'));
    rows[0].querySelector('a.link').click();
    expect(navigate).toHaveBeenCalledWith(['/movement/delivery'], { queryParams: { trackingNumber: 'T-AAA1', from: 'pending' } });
  });

  it('steps back a page when the current one is empty', () => {
    const f = create(true);
    list.mockReturnValueOnce(of({ ...emptyPage(), page: 1, totalElements: 2, totalPages: 1 }));
    f.componentInstance.load(1);
    expect(list.mock.lastCall![0]).toMatchObject({ page: 0 });
    expect(f.componentInstance.page().content.length).toBe(2);
  });
});
