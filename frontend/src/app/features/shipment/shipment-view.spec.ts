import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { FollowUpService } from '@core/services/follow-up.service';
import { NotificationService } from '@core/services/notification.service';
import { TicketService } from '@core/services/ticket.service';
import { ShipmentBusCrossingCard } from '@features/bus-depot/shipment-bus-crossing-card';
import { ShipmentCommunicationCard } from '@features/communication/components/shipment-communication-card';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ChargeSummary } from './components/charge-summary';
import { ShipmentHistoryCard } from './components/shipment-history-card';
import { TrackingCard } from './components/tracking-card';
import { EwayBillActionsService } from './eway-bill-actions.service';
import { EwayBillService } from './eway-bill.service';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentView } from './shipment-view';
import { ShipmentService } from './shipment.service';

const SHIPMENT = {
  id: 's1', shipmentNumber: 'PUNE000001', status: 'BOOKED', version: 1, actualWeight: 10, chargeableWeight: 10,
  numberOfPackages: 3, items: [], invoices: [], bookingDate: '2026-12-26'
};
const EMPTY_PAGE = { content: [] };

/** The admin's weight / rate editor, on a shipment whose customer is or is not charged per box. */
describe('ShipmentView — Rate/KG field', () => {
  function render(perBoxCustomer: boolean): string {
    TestBed.configureTestingModule({
      imports: [ShipmentView],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 's1' }, queryParamMap: { get: () => null } } } },
        { provide: ShipmentService, useValue: {
          get: () => of(SHIPMENT), timeline: () => of([]), history: () => of([]), deliveryRun: () => of(null),
          paymentModeChange: () => of(null), charges: () => of({ freight: 900, perBoxCustomer })
        } },
        { provide: AuthService, useValue: { hasRole: () => true, hasAnyRole: () => true, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true, canAccess: () => true } },
        { provide: MasterDataService, useValue: { options: () => of([]) } },
        { provide: TicketService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: FollowUpService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: ShipmentMovementService, useValue: { userDirectory: () => of(new Map()) } },
        { provide: ManifestService, useValue: {} },
        { provide: VehicleService, useValue: {} },
        { provide: EwayBillService, useValue: {} },
        { provide: EwayBillActionsService, useValue: {} },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: DialogService, useValue: {} },
        { provide: MatDialog, useValue: {} }
      ]
    }).overrideComponent(ShipmentView, {
      remove: { imports: [ShipmentHistoryCard, TrackingCard, ShipmentBusCrossingCard, ShipmentCommunicationCard, ChargeSummary] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const fixture = TestBed.createComponent(ShipmentView);
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).querySelector('.rate-edit')!.textContent ?? '';
  }

  it('offers Rate/KG for a per-KG shipment', () => {
    expect(render(false)).toContain('Rate/KG');
  });

  it('hides Rate/KG, but keeps the weight, for a per-box customer', () => {
    const editor = render(true);
    expect(editor).toContain('Weight (kg)');
    expect(editor).not.toContain('Rate/KG');
  });
});
