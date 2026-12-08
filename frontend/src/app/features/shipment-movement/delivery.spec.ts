import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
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

const row = (id: string) => ({ id, shipmentNumber: id, trackingNumber: `T-${id}`, receiverName: 'R', status: 'IN_SCAN' });

describe('Delivery worklist', () => {
  const list = vi.fn((q: { status: string }) => of({ content: q.status === 'IN_SCAN' ? [row('AAA1'), row('BBB2')] : [] }));

  function create() {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: { user: signal(null), roles: () => [], permissions: () => [] } },
        { provide: ActingBranchService, useValue: { effectiveId: signal(null), canAct: () => true, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: {} },
        { provide: ShipmentService, useValue: { list } },
        { provide: ShipmentMovementService, useValue: {} },
        { provide: PodService, useValue: {} },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]) } }
      ]
    });
    const f = TestBed.createComponent(Delivery);
    f.detectChanges();
    return f;
  }

  it('filters the list while typing', () => {
    const f = create();
    expect(f.nativeElement.textContent).toContain('AAA1');
    f.componentInstance.searchControl.setValue('bbb');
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
});
