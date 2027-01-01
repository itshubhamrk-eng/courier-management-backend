import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router, provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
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
import { ShipmentDocPrintService } from '@features/shipment-movement/shipment-doc-print.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { ChargeSummary } from './components/charge-summary';
import { ShipmentHistoryCard } from './components/shipment-history-card';
import { TrackingCard } from './components/tracking-card';
import { EwayBillActionsService } from './eway-bill-actions.service';
import { EwayBillService } from './eway-bill.service';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentView } from './shipment-view';
import { ShipmentService } from './shipment.service';
import { NotDeliveredService } from '@features/shipment-movement/not-delivered/not-delivered.service';

const SHIPMENT = {
  id: 's1', shipmentNumber: 'PUNE000001', status: 'BOOKED', version: 1, actualWeight: 10, chargeableWeight: 10,
  numberOfPackages: 3, items: [], invoices: [], bookingDate: '2026-12-26'
};
const EMPTY_PAGE = { content: [] };

/** The admin's weight / rate editor, on a shipment whose customer is or is not charged per box. */
describe('ShipmentView — Rate/KG field', () => {
  function render(perBoxCustomer: boolean, shipment: object = SHIPMENT): HTMLElement {
    TestBed.configureTestingModule({
      imports: [ShipmentView],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 's1' }, queryParamMap: { get: () => null } } } },
        { provide: ShipmentService, useValue: {
          get: () => of(shipment), timeline: () => of([]), history: () => of([]), deliveryRun: () => of(null),
          paymentModeChange: () => of(null), charges: () => of({ freight: 900, perBoxCustomer })
        } },
        { provide: AuthService, useValue: { hasRole: () => true, hasAnyRole: () => true, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true, canAccess: () => true, hasAnyRole: () => true, hasPermission: () => true } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: TicketService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: FollowUpService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: ShipmentMovementService, useValue: { userDirectory: () => of(new Map()) } },
        { provide: ManifestService, useValue: {} },
        { provide: VehicleService, useValue: {} },
        { provide: EwayBillService, useValue: {} },
        { provide: EwayBillActionsService, useValue: {} },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: ShipmentDocPrintService, useValue: {} },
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
    return fixture.nativeElement as HTMLElement;
  }
  const editorText = (perBox: boolean) => render(perBox).querySelector('.rate-edit')!.textContent ?? '';

  it('offers Rate/KG for a per-KG shipment', () => {
    expect(editorText(false)).toContain('Rate/KG');
  });

  it('shows a Rate Not Setup badge only on a shipment booked without a rate', () => {
    expect(render(false, { ...SHIPMENT, rateNotSet: true }).querySelector('.rate-not-set')?.textContent)
      .toContain('Rate Not Setup');
    TestBed.resetTestingModule();
    expect(render(false).querySelector('.rate-not-set')).toBeNull();
  });

  it('shows an At customer badge only while the parcel awaits pickup', () => {
    expect(render(false, { ...SHIPMENT, bookedAt: 'CUSTOMER', pickupReceivedAt: null }).querySelector('.at-customer')?.textContent)
      .toContain('At customer');
    TestBed.resetTestingModule();
    expect(render(false, { ...SHIPMENT, bookedAt: 'CUSTOMER', pickupReceivedAt: '2027-01-01T10:00:00Z' })
      .querySelector('.at-customer')).toBeNull();
  });

  it('hides Rate/KG, but keeps the weight, for a per-box customer', () => {
    const editor = editorText(true);
    expect(editor).toContain('Weight (kg)');
    expect(editor).not.toContain('Rate/KG');
  });
});

/** Tracked shipment → print the DRS it went out on and any manifest leg it travelled on. */
describe('ShipmentView — Print DRS / Print Manifest', () => {
  const printDrs = vi.fn();
  const printManifest = vi.fn();
  const navigate = vi.fn();
  const notifyError = vi.fn();

  const LEG1 = { id: 'm1', manifestNumber: 'MF-1', status: 'COMPLETED', createdAt: '2026-12-27T08:00:00Z' };
  const LEG2 = { id: 'm2', manifestNumber: 'MF-2', status: 'DISPATCHED', createdAt: '2026-12-28T08:00:00Z' };
  const DRS = { drsNumber: 'DRS-5', deliveryBranchId: 'b2', deliveryUserId: 'u1', status: 'OUT_FOR_DELIVERY', assignedAt: '2026-12-29T08:00:00Z' };

  function render(opts: { print?: string | null; drs?: unknown; legs?: unknown[]; steps?: unknown[] }) {
    printDrs.mockReset(); printManifest.mockReset(); navigate.mockReset(); notifyError.mockReset();
    navigate.mockResolvedValue(true);
    const legs = opts.legs ?? [];
    TestBed.configureTestingModule({
      imports: [ShipmentView],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: {
          paramMap: { get: () => 's1' },
          queryParamMap: { get: (k: string) => k === 'print' ? opts.print ?? null : null }
        } } },
        { provide: ShipmentService, useValue: {
          get: () => of({ ...SHIPMENT, manifestId: null }), timeline: () => of(opts.steps ?? []),
          history: () => of(legs.map((m) => ({ manifestId: (m as { id: string }).id, status: 'MANIFEST_CREATED', changedAt: (m as { createdAt: string }).createdAt }))),
          deliveryRun: () => of(opts.drs ?? null),
          paymentModeChange: () => of(null), charges: () => of({ freight: 900 })
        } },
        { provide: AuthService, useValue: { hasRole: () => true, hasAnyRole: () => true, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true, canAccess: () => true, hasAnyRole: () => true, hasPermission: () => true } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: TicketService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: FollowUpService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: ShipmentMovementService, useValue: { userDirectory: () => of(new Map([['u1', { name: 'Ravi', mobile: '99' }]])) } },
        { provide: ManifestService, useValue: { get: (id: string) => of(legs.find((m) => (m as { id: string }).id === id)) } },
        { provide: VehicleService, useValue: {} },
        { provide: EwayBillService, useValue: {} },
        { provide: EwayBillActionsService, useValue: {} },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: ShipmentDocPrintService, useValue: { printDrs, printManifest } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: notifyError, info: vi.fn(), warn: vi.fn() } },
        { provide: DialogService, useValue: {} },
        { provide: MatDialog, useValue: {} }
      ]
    }).overrideComponent(ShipmentView, {
      remove: { imports: [ShipmentHistoryCard, TrackingCard, ShipmentBusCrossingCard, ShipmentCommunicationCard, ChargeSummary] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockImplementation(navigate);
    const fixture = TestBed.createComponent(ShipmentView);
    fixture.detectChanges();
    return fixture;
  }

  function button(el: HTMLElement, label: string): HTMLElement[] {
    return Array.from(el.querySelectorAll('app-button'))
      .filter((b) => b.querySelector('span')?.textContent?.trim() === label) as HTMLElement[];
  }

  it('Print DRS in the DRS card prints that run, with its delivery person', () => {
    const f = render({ drs: DRS });
    const [b] = button(f.nativeElement, 'Print DRS');
    b.querySelector('button')!.click();
    expect(printDrs).toHaveBeenCalledWith(DRS, 'Ravi');
  });

  it('each manifest leg row has its own Print Manifest', () => {
    const f = render({ legs: [LEG1, LEG2] });
    const buttons = button(f.nativeElement, 'Print Manifest');
    expect(buttons.length).toBe(2);
    buttons[0].querySelector('button')!.click();
    expect(printManifest).toHaveBeenCalledWith(LEG1);
  });

  it('shows no print buttons when there is no manifest or DRS', () => {
    const f = render({});
    expect(button(f.nativeElement, 'Print DRS').length).toBe(0);
    expect(button(f.nativeElement, 'Print Manifest').length).toBe(0);
  });

  it('?print=drs prints the DRS once and drops the param', () => {
    render({ print: 'drs', drs: DRS });
    expect(printDrs).toHaveBeenCalledTimes(1);
    expect(printDrs).toHaveBeenCalledWith(DRS, 'Ravi');
    expect(navigate).toHaveBeenCalledWith([], { queryParams: { print: null }, queryParamsHandling: 'merge', replaceUrl: true });
  });

  it('?print=manifest prints the latest leg once and drops the param', () => {
    render({ print: 'manifest', legs: [LEG1, LEG2] });
    expect(printManifest).toHaveBeenCalledTimes(1);
    expect(printManifest).toHaveBeenCalledWith(LEG2);
    expect(navigate).toHaveBeenCalledWith([], { queryParams: { print: null }, queryParamsHandling: 'merge', replaceUrl: true });
  });

  it('?print=drs with no DRS says so', () => {
    render({ print: 'drs' });
    expect(printDrs).not.toHaveBeenCalled();
    expect(notifyError).toHaveBeenCalledWith('Not on a DRS yet.');
  });

  const STEPS = [
    { status: 'MANIFEST_CREATED', label: 'Manifest Creation Created', completed: true, changedAt: '2026-12-28T08:00:00Z' },
    { status: 'OUT_FOR_DELIVERY', label: 'DRS', completed: true, changedAt: '2026-12-29T08:00:00Z' }
  ];
  function timelineButton(el: HTMLElement, label: string): HTMLElement[] {
    return button(el.querySelector('.tl') as HTMLElement, label);
  }

  it('Timeline: Print Manifest on the manifest step prints the latest leg', () => {
    const f = render({ legs: [LEG1, LEG2], steps: STEPS });
    const [b] = timelineButton(f.nativeElement, 'Print Manifest');
    b.querySelector('button')!.click();
    expect(printManifest).toHaveBeenCalledWith(LEG2);
  });

  it('Timeline: Print DRS on the DRS step prints that run', () => {
    const f = render({ drs: DRS, steps: STEPS });
    const [b] = timelineButton(f.nativeElement, 'Print DRS');
    b.querySelector('button')!.click();
    expect(printDrs).toHaveBeenCalledWith(DRS, 'Ravi');
  });

  it('Timeline: no print buttons when the shipment has no manifest or DRS yet', () => {
    const f = render({ steps: STEPS });
    expect(timelineButton(f.nativeElement, 'Print Manifest').length).toBe(0);
    expect(timelineButton(f.nativeElement, 'Print DRS').length).toBe(0);
  });

  it('?print=manifest with no manifest says so', () => {
    render({ print: 'manifest' });
    expect(printManifest).not.toHaveBeenCalled();
    expect(notifyError).toHaveBeenCalledWith('Not on a manifest yet.');
  });
});

/** Track → shipment page: a hub user fixes "Booked at" (Hub / Customer) while it is still BOOKED. */
describe('ShipmentView — change Booked at', () => {
  const changeBookedAt = vi.fn();
  const confirm = vi.fn();
  const notifySuccess = vi.fn();
  const notifyError = vi.fn();
  const get = vi.fn();
  let fixture: { detectChanges(): void };
  const HUB = { id: 'hub1', branchType: 'HUB' };
  const CP = { id: 'cp1', branchType: 'CP' };

  function render(opts: { shipment?: object; branch?: object; canUpdate?: boolean; user?: object | null; ok?: boolean }) {
    changeBookedAt.mockReset(); confirm.mockReset(); notifySuccess.mockReset(); notifyError.mockReset();
    confirm.mockReturnValue(of(opts.ok ?? true));
    const shipment = { ...SHIPMENT, bookingBranchId: 'hub1', bookedAt: 'HUB', manifestId: null, ...(opts.shipment ?? {}) };
    changeBookedAt.mockReturnValue(of({ ...shipment, bookedAt: 'CUSTOMER' }));
    get.mockReset(); get.mockReturnValue(of(shipment));
    TestBed.configureTestingModule({
      imports: [ShipmentView],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 's1' }, queryParamMap: { get: () => null } } } },
        { provide: ShipmentService, useValue: {
          get, timeline: () => of([]), history: () => of([]), deliveryRun: () => of(null),
          paymentModeChange: () => of(null), charges: () => of({ freight: 900 }), changeBookedAt
        } },
        { provide: AuthService, useValue: { hasRole: () => false, hasAnyRole: () => false, user: () => opts.user ?? null } },
        { provide: PermissionService, useValue: { can: () => opts.canUpdate ?? true, canAccess: () => true, hasAnyRole: () => true, hasPermission: () => true } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([opts.branch ?? HUB]) } },
        { provide: TicketService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: FollowUpService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: ShipmentMovementService, useValue: { userDirectory: () => of(new Map()) } },
        { provide: ManifestService, useValue: {} },
        { provide: VehicleService, useValue: {} },
        { provide: EwayBillService, useValue: {} },
        { provide: EwayBillActionsService, useValue: {} },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: ShipmentDocPrintService, useValue: {} },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: notifySuccess, error: notifyError } },
        { provide: DialogService, useValue: { confirm } },
        { provide: MatDialog, useValue: {} }
      ]
    }).overrideComponent(ShipmentView, {
      remove: { imports: [ShipmentHistoryCard, TrackingCard, ShipmentBusCrossingCard, ShipmentCommunicationCard, ChargeSummary] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const f = TestBed.createComponent(ShipmentView);
    fixture = f;
    f.detectChanges();
    return f.nativeElement as HTMLElement;
  }
  const option = (el: HTMLElement, label: string) =>
    Array.from(el.querySelectorAll<HTMLButtonElement>('.booked-at__choice button')).find((b) => b.textContent?.trim() === label);

  it('shows Booked at: Hub with a Hub / Customer choice on a booked hub shipment', () => {
    const el = render({});
    expect(el.querySelector('.booked-at')?.textContent).toContain('Booked at');
    expect(option(el, 'Hub')).toBeTruthy();
    expect(option(el, 'Customer')).toBeTruthy();
  });

  it('confirms, calls the server and reports success', () => {
    const el = render({});
    option(el, 'Customer')!.click();
    expect(confirm).toHaveBeenCalledWith(expect.objectContaining({ message: 'Change Booked at to Customer?' }));
    expect(changeBookedAt).toHaveBeenCalledWith('s1', 'CUSTOMER', 1);
    expect(notifySuccess).toHaveBeenCalledWith('Booked at changed to Customer.');
  });

  it('does nothing when the confirm is declined', () => {
    const el = render({ ok: false });
    option(el, 'Customer')!.click();
    expect(changeBookedAt).not.toHaveBeenCalled();
  });

  it('shows the server message when the change is refused', () => {
    const el = render({});
    changeBookedAt.mockReturnValue(throwError(() => ({ error: { message: 'Booked at can only change while the shipment is booked and on no manifest.' } })));
    option(el, 'Customer')!.click();
    expect(notifyError).toHaveBeenCalledWith('Booked at can only change while the shipment is booked and on no manifest.');
  });

  it('reloads after a refused save, so Hub stays chosen and the buttons work again', () => {
    const el = render({});
    changeBookedAt.mockReturnValue(throwError(() => ({ status: 409, error: { message: 'Changed by someone else.' } })));
    option(el, 'Customer')!.click();
    fixture.detectChanges();
    expect(get).toHaveBeenCalledTimes(2);
    expect(option(el, 'Hub')!.classList).toContain('active');
    expect(option(el, 'Customer')!.classList).not.toContain('active');
    expect(option(el, 'Hub')!.disabled).toBe(false);
    expect(option(el, 'Customer')!.disabled).toBe(false);
  });

  it('asks "Change Booked at to Hub?" when going back to Hub', () => {
    const el = render({ shipment: { bookedAt: 'CUSTOMER' } });
    option(el, 'Hub')!.click();
    expect(confirm).toHaveBeenCalledWith(expect.objectContaining({ message: 'Change Booked at to Hub?' }));
  });

  it('is plain text once received at the hub, with the received time', () => {
    const el = render({ shipment: { bookedAt: 'CUSTOMER', status: 'READY_FOR_MANIFEST', manifestId: null, pickupReceivedAt: '2027-01-01T10:09:00Z' } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
    expect(el.querySelector('.booked-at')?.textContent).toContain('Customer — received at hub 01 Jan 2027');
  });

  it('is plain text while on a manifest', () => {
    const el = render({ shipment: { manifestId: 'm1' } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
  });

  it('is plain text past BOOKED', () => {
    const el = render({ shipment: { status: 'MANIFEST_CREATED' } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
    expect(el.querySelector('.booked-at')?.textContent).toContain('Hub');
  });

  it('is plain text for an MSRTC booking', () => {
    const el = render({ shipment: { flowType: 'MSRTC' } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
  });

  it('is plain text for a branch (non-hub) booking', () => {
    const el = render({ branch: { ...CP, id: 'hub1' } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
  });

  it('is offered to the booking hub user without edit rights', () => {
    const el = render({ canUpdate: false, user: { branchId: null, hubId: 'hub1' } });
    expect(option(el, 'Customer')).toBeTruthy();
  });

  it('is hidden from another branch user without edit rights', () => {
    const el = render({ canUpdate: false, user: { branchId: 'other', hubId: null } });
    expect(el.querySelector('.booked-at__choice')).toBeNull();
  });
});

describe('ShipmentView — Not delivered', () => {
  const open = vi.fn();
  function render(status: string, allowed = true) {
    const get = vi.fn(() => of({ ...SHIPMENT, status }));
    TestBed.configureTestingModule({
      imports: [ShipmentView],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 's1' }, queryParamMap: { get: () => null } } } },
        { provide: ShipmentService, useValue: {
          get, timeline: () => of([]), history: () => of([]), deliveryRun: () => of(null),
          paymentModeChange: () => of(null), charges: () => of(null)
        } },
        { provide: AuthService, useValue: { hasRole: () => true, hasAnyRole: () => true, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true, canAccess: () => true, hasAnyRole: () => allowed, hasPermission: () => false } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: TicketService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: FollowUpService, useValue: { search: () => of(EMPTY_PAGE) } },
        { provide: ShipmentMovementService, useValue: { userDirectory: () => of(new Map()) } },
        { provide: ManifestService, useValue: {} },
        { provide: VehicleService, useValue: {} },
        { provide: EwayBillService, useValue: {} },
        { provide: EwayBillActionsService, useValue: {} },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: ShipmentDocPrintService, useValue: {} },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: DialogService, useValue: {} },
        { provide: MatDialog, useValue: {} },
        { provide: NotDeliveredService, useValue: { open } }
      ]
    }).overrideComponent(ShipmentView, {
      remove: { imports: [ShipmentHistoryCard, TrackingCard, ShipmentBusCrossingCard, ShipmentCommunicationCard, ChargeSummary] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const fixture = TestBed.createComponent(ShipmentView);
    fixture.detectChanges();
    const button = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((b) => b.textContent?.includes('Not delivered'));
    return { button, get };
  }

  it('is offered only while the shipment is out for delivery', () => {
    expect(render('OUT_FOR_DELIVERY').button).toBeTruthy();
    TestBed.resetTestingModule();
    expect(render('DELIVERED').button).toBeUndefined();
    TestBed.resetTestingModule();
    expect(render('OUT_FOR_DELIVERY', false).button).toBeUndefined();
  });

  it('reloads the shipment after the attempt is recorded', () => {
    open.mockReset().mockReturnValue(of({ attemptNo: 1, outcome: 'RETRY' }));
    const { button, get } = render('OUT_FOR_DELIVERY');
    get.mockClear();
    button!.click();
    expect(open).toHaveBeenCalledWith({ shipmentId: 's1', shipmentNumber: 'PUNE000001' }, expect.any(Function));
    expect(get).toHaveBeenCalledTimes(1);
  });
});
