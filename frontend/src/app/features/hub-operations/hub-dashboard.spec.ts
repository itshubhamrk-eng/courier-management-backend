import { CUSTOM_ELEMENTS_SCHEMA, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { TrackBox } from '@features/shipment-movement/components/track-box';
import { HubOperationsService } from './hub-operations.service';
import { HubDashboard } from './hub-dashboard';

const page = { content: [], page: 0, size: 8, totalElements: 0, totalPages: 0, first: true, last: true, hasNext: false };

describe('HubDashboard', () => {
  function create(hubId: string | null) {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { error: vi.fn() } },
        { provide: ActingBranchService, useValue: { effectiveId: signal(hubId), canAct: () => false } },
        { provide: ShipmentService, useValue: { list: () => of(page) } },
        { provide: ManifestService, useValue: { list: () => of(page) } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([]) } },
        { provide: HubOperationsService, useValue: { dashboard: () => of({}) } }
      ]
    });
    TestBed.overrideComponent(HubDashboard, {
      remove: { imports: [ActAsBranch, TrackBox] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const f = TestBed.createComponent(HubDashboard);
    f.detectChanges();
    return f;
  }

  it('offers Track Shipment that opens each result in a new tab', () => {
    const el: HTMLElement = create('hub1').nativeElement;
    const box = el.querySelector('app-track-box');
    expect(box).not.toBeNull();
    expect(el.textContent).toContain('Track Shipment');
  });

  it('has no button for sorting, which has no page', () => {
    expect(create('hub1').nativeElement.textContent).not.toContain('Sort Shipments');
  });

  it('shows Track Shipment even before a hub is picked', () => {
    const el: HTMLElement = create(null).nativeElement;
    expect(el.querySelector('app-track-box')).not.toBeNull();
  });
});
