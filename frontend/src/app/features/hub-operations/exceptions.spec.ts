import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Subject, of } from 'rxjs';
import { vi } from 'vitest';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { emptyPage } from '@core/models/page.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { HubExceptions } from './exceptions';
import { HubOperationsService } from './hub-operations.service';

describe('HubExceptions for an admin without a branch', () => {
  it('asks for a hub instead of loading forever, then shows only the picked hub', () => {
    const branch = signal<string | null>(null);
    const replies: Record<string, Subject<unknown>> = { h1: new Subject(), h2: new Subject() };
    const listExceptions = vi.fn((q: { hubBranchId: string }) => replies[q.hubBranchId]);
    TestBed.configureTestingModule({
      providers: [
        { provide: ActingBranchService, useValue: { effectiveId: branch, canAct: () => true, acting: () => null, set: vi.fn() } },
        { provide: NotificationService, useValue: {} },
        { provide: ShipmentService, useValue: {} },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]) } },
        { provide: HubOperationsService, useValue: { listExceptions } }
      ]
    });
    const f = TestBed.createComponent(HubExceptions);
    f.detectChanges();
    expect(f.componentInstance.loading()).toBe(false);
    expect(listExceptions).not.toHaveBeenCalled();
    expect(f.nativeElement.textContent).toContain('No hub selected');

    branch.set('h1');
    f.detectChanges();
    branch.set('h2');
    f.detectChanges();
    replies['h2'].next({ ...emptyPage(), totalElements: 2, content: [
      { id: 'e1', shipmentId: 'raw-id', shipmentNumber: 'PUN-000001', exceptionType: 'DAMAGED', status: 'OPEN', raisedAt: '2026-12-09T05:00:00Z' }] });
    replies['h1'].next({ ...emptyPage(), totalElements: 9 });
    expect(f.componentInstance.page().totalElements).toBe(2);
    f.detectChanges();
    expect(f.nativeElement.textContent).toContain('PUN-000001');
    expect(f.nativeElement.textContent).not.toContain('raw-id');
  });
});
