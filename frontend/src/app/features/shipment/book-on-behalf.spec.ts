import { CUSTOM_ELEMENTS_SCHEMA, Type, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { BusCrossingEditor } from '@features/bus-depot/bus-crossing-editor';
import { BusDepotService } from '@features/bus-depot/bus-depot.service';
import { BranchService } from '@features/branch/branch.service';
import { BusinessCustomerService } from '@features/business-customer/business-customer.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { CustomerService } from '@features/customer/customer.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PickupService } from '@features/pdp/pickup.service';
import { SettingsService } from '@features/settings/settings.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { BookOnBehalf } from '@shared/components/book-on-behalf/book-on-behalf';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiSelect } from '@shared/components/ui-select/ui-select';
import { ChargeSummary } from './components/charge-summary';
import { ItemEntryGrid } from './components/item-entry-grid';
import { VoiceMicButton } from './components/voice-mic-button';
import { ConsignmentBooking } from './consignment-booking';
import { EwayBillService } from './eway-bill.service';
import { FreightCalculationService } from './freight-calculation.service';
import { QuickBooking } from './quick-booking';
import { ShipmentCreate } from './shipment-create';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentService } from './shipment.service';

const FREIGHT = { rateSource: 'STATION_DISTRICT', ratePerKg: 12, baseFreight: 120, odaCharge: 0, totalFreight: 120, chargeableWeight: 10 };
const PRICING = {
  chargeBreakup: { freight: 0, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, gstAmount: 0,
    discount: 0, roundOff: 0, netAmount: 0, applicableCharges: 0, applicableChargeLines: [] }
};
const DIRECTORY = [
  { id: 'h1', branchName: 'PUNE HUB', branchCode: 'PNHUB', branchType: 'HUB' },
  { id: 'c1', branchName: 'Kothrud CP', branchCode: 'KOTH', branchType: 'CP' },
  { id: 'v1', branchName: 'Fast Movers', branchCode: 'V01', branchType: 'PICKUP_DELIVERY_PARTNER' },
  { id: 'h2', branchName: 'NASHIK HUB', branchCode: 'NSHUB', branchType: 'HUB' },
  { id: 'o1', branchName: 'Camp Office', branchCode: 'CAMP', branchType: 'BRANCH' }
];

function setup<T>(type: Type<T>, branch = 'h1') {
  const branchId = signal(branch);
  const create = vi.fn(() => of({ id: 's1', shipmentNumber: 'N1' }));
  const preview = vi.fn(() => of(PRICING));
  const calculate = vi.fn(() => of(FREIGHT));
  TestBed.configureTestingModule({
    imports: [type],
    providers: [
      provideRouter([{ path: '**', children: [] }]),
      { provide: ActivatedRoute, useValue: { snapshot: { data: {}, queryParamMap: { get: () => null }, paramMap: { get: () => null } } } },
      { provide: AuthService, useValue: { hasRole: () => false, hasAnyRole: () => false, user: () => null } },
      { provide: PermissionService, useValue: { can: () => true, hasRole: () => false } },
      { provide: ActingBranchService, useValue: { effectiveId: branchId, canAct: () => false } },
      { provide: BreadcrumbService, useValue: { set: vi.fn() } },
      { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
      { provide: BusinessCustomerService, useValue: { businessCustomers: () => of({ content: [] }) } },
      { provide: CustomerService, useValue: { list: () => of({ content: [] }) } },
      { provide: MasterDataService, useValue: {
        options: (key: string) => of(key === 'service-types' ? [{ value: 's1', label: 'Standard' }] : []),
        serviceTypeDirectory: () => of([]), list: () => of({ content: [] }), pincodeAreas: () => of([]),
        branchDirectory: () => of(DIRECTORY)
      } },
      { provide: SettingsService, useValue: { get: () => of({}) } },
      { provide: CompanyProfileService, useValue: {} },
      { provide: ShipmentService, useValue: { create, preview, get: () => of({}), charges: () => of({}), uploadImage: () => of({}) } },
      { provide: EwayBillService, useValue: {} },
      { provide: PickupService, useValue: {} },
      { provide: BusDepotService, useValue: {} },
      { provide: ShipmentPrintDataService, useValue: { buildMany: () => of([]) } },
      { provide: FreightCalculationService, useValue: { calculate } },
      { provide: BranchService, useValue: { getSilently: () => of({ id: 'h1', rateType: 'PER_KG' }) } }
    ]
  }).overrideComponent(type as Type<unknown>, {
    remove: { imports: [ActAsBranch, ItemEntryGrid, ChargeSummary, VoiceMicButton, UiAutocomplete, UiSelect,
      UiButton, UiCard, BusCrossingEditor] },
    add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
  });
  const fixture = TestBed.createComponent(type);
  fixture.detectChanges();
  return { fixture, el: fixture.nativeElement as HTMLElement, branchId, create, preview, calculate,
    screen: fixture.componentInstance as any };
}

const body = (fn: ReturnType<typeof vi.fn>) => (fn.mock.lastCall as unknown as Record<string, unknown>[])[0];

describe('Book on behalf of — picker', () => {
  function picker(hubId: string | null) {
    TestBed.configureTestingModule({
      imports: [BookOnBehalf],
      providers: [{ provide: MasterDataService, useValue: { branchDirectory: () => of(DIRECTORY) } }]
    });
    const fixture = TestBed.createComponent(BookOnBehalf);
    fixture.componentRef.setInput('hubId', hubId);
    fixture.detectChanges();
    return fixture;
  }

  it('shows for a hub', () => {
    expect((picker('h1').nativeElement as HTMLElement).textContent).toContain('Book on behalf of');
  });

  it('shows nothing for a branch that is not a hub', () => {
    expect((picker('c1').nativeElement as HTMLElement).textContent).not.toContain('Book on behalf of');
  });

  it('offers branches, CPs and vendors, never a hub', () => {
    const f = picker('h1');
    const options = (f.componentInstance as any).options() as { value: string; label: string }[];
    expect(options.map((o) => o.value)).toEqual(['o1', 'v1', 'c1']);
    expect(options.some((o) => o.label.includes('HUB'))).toBe(false);
    expect(options.find((o) => o.value === 'v1')!.label).toBe('Fast Movers — Vendor');
  });

  it('once picked, says who pays and where the parcel stays', () => {
    const f = picker('h1');
    f.componentInstance.control.setValue('c1');
    f.detectChanges();
    expect(f.componentInstance.branchId()).toBe('c1');
    expect((f.nativeElement as HTMLElement).querySelector('.obo__note')!.textContent!.trim())
      .toBe('Booked for Kothrud CP: its wallet, rates and commission. Parcel stays at PUNE HUB.');
    f.componentInstance.control.setValue(null);
    expect(f.componentInstance.branchId()).toBeNull();
  });

  it('ignores typed text that is not a branch', () => {
    const f = picker('h1');
    f.componentInstance.control.setValue('Koth');
    expect(f.componentInstance.branchId()).toBeNull();
  });

  it('drops the pick when the booking branch is no longer a hub', () => {
    const f = picker('h1');
    f.componentInstance.branchId.set('c1');
    f.componentRef.setInput('hubId', 'c1');
    f.detectChanges();
    expect(f.componentInstance.branchId()).toBeNull();
  });
});

describe('Book on behalf of — booking screens', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function book({ fixture, screen }: { fixture: { detectChanges(): void }; screen: any }) {
    screen.form.patchValue({ senderName: 'A', senderAddress: 'Addr', senderContact: '9876543210',
      receiverName: 'B', receiverAddress: 'Addr', receiverContact: '9876543210', serviceTypeId: 's1',
      paymentModeId: 'p1', declaredValue: 100, deliveryPincode: '400008', destinationAreaId: 'a1' });
    screen.rawPricing.set(PRICING);
    screen.freightCalc.set(FREIGHT);
    screen.book();
    fixture.detectChanges();
  }

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    const screenType = type as Type<ShipmentCreate>;

    it(`${name}: a hub sees the picker; a normal hub booking sends nothing`, () => {
      const s = setup(screenType);
      expect(s.el.querySelector('app-book-on-behalf')).not.toBeNull();
      book(s);
      expect(body(s.create)['bookingBranchId']).toBe('h1');
      expect(body(s.create)['onBehalfOfBranchId']).toBeUndefined();
    });

    it(`${name}: on behalf of a branch, priced at its rates and booked for it by the hub`, () => {
      const s = setup(screenType);
      s.screen.onBehalfChanged('c1');
      s.screen.form.patchValue({ deliveryPincode: '400008', destinationAreaId: 'a1', serviceTypeId: 's1', paymentModeId: 'p1' });
      s.screen.weight.set({ actual: 5, volumetric: 0, chargeable: 5 });
      s.screen.manualRatePerKg.set(10); // Consignment Booking with no TBB customer prices at a typed rate
      s.screen.freightCalc$().subscribe();
      expect(body(s.calculate)['bookingBranchId']).toBe('c1');
      s.screen.priceIt$().subscribe();
      expect(body(s.preview)).toMatchObject({ bookingBranchId: 'h1', onBehalfOfBranchId: 'c1' });
      book(s);
      expect(body(s.create)).toMatchObject({ bookingBranchId: 'h1', onBehalfOfBranchId: 'c1' });
    });

    it(`${name}: a branch that is not a hub never sends it`, () => {
      const s = setup(screenType, 'c1');
      expect(s.el.querySelector('app-book-on-behalf')).toBeNull();
      s.screen.onBehalfOf.set('v1');
      book(s);
      expect(body(s.create)['onBehalfOfBranchId']).toBeUndefined();
    });

    it(`${name}: switching the acting branch clears the pick`, () => {
      const s = setup(screenType);
      s.screen.onBehalfChanged('c1');
      s.branchId.set('c1');
      s.fixture.detectChanges();
      expect(s.screen.onBehalfOf()).toBeNull();
    });
  }

  describe('Instant Booking', () => {
    function fill(s: ReturnType<typeof setup<QuickBooking>>) {
      const q = s.screen;
      q.clientId.set('c9'); q.consignor.set('Acme'); q.senderPincode.set('411001'); q.weight.set('2');
      q.consignee.set('B'); q.receiverPincode.set('440001'); q.address.set('Addr'); q.phone.set('9876543210');
      q.declared.set('100'); q.serviceId.set('s1'); q.paymentModeId = 'p1';
    }

    it('books for the picked branch, prices at its rates, and keeps it for the next parcel', () => {
      const s = setup(QuickBooking);
      expect(s.el.querySelector('app-book-on-behalf')).not.toBeNull();
      s.screen.onBehalfChanged('c1');
      fill(s);
      s.screen.book(false);
      expect(body(s.create)).toMatchObject({ bookingBranchId: 'h1', onBehalfOfBranchId: 'c1' });
      // Next parcel: still for the same branch.
      expect(s.screen.onBehalfOf()).toBe('c1');
      fill(s);
      s.screen.book(false);
      expect(body(s.create)['onBehalfOfBranchId']).toBe('c1');
      // Rates come from the branch's own freight, and the preview names it too.
      fill(s);
      s.screen.loadRates$().subscribe();
      expect(body(s.calculate)['bookingBranchId']).toBe('c1');
      expect(body(s.preview)).toMatchObject({ bookingBranchId: 'h1', onBehalfOfBranchId: 'c1' });
    });

    it('a normal hub booking sends nothing extra', () => {
      const s = setup(QuickBooking);
      fill(s);
      s.screen.book(false);
      expect(body(s.create)['onBehalfOfBranchId']).toBeUndefined();
    });

    it('a branch that is not a hub sees no picker and sends nothing', () => {
      const s = setup(QuickBooking, 'c1');
      expect(s.el.querySelector('app-book-on-behalf')).toBeNull();
      s.screen.onBehalfOf.set('v1');
      fill(s);
      s.screen.book(false);
      expect(body(s.create)['onBehalfOfBranchId']).toBeUndefined();
    });
  });
});
