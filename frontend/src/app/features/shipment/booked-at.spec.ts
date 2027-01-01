import { CUSTOM_ELEMENTS_SCHEMA, Type, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { Shipment } from '@core/models/shipment.model';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { isAwaitingPickup } from '@core/utils/booked-at.util';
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
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiSelect } from '@shared/components/ui-select/ui-select';
import { ChargeSummary } from './components/charge-summary';
import { ItemEntryGrid } from './components/item-entry-grid';
import { ShipmentTable } from './components/shipment-table';
import { VoiceMicButton } from './components/voice-mic-button';
import { ConsignmentBooking } from './consignment-booking';
import { EwayBillService } from './eway-bill.service';
import { FreightCalculationService } from './freight-calculation.service';
import { QuickBooking } from './quick-booking';
import { ShipmentCreate } from './shipment-create';
import { ShipmentEdit } from './shipment-edit';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentService } from './shipment.service';

const FREIGHT = { rateSource: 'STATION_DISTRICT', ratePerKg: 12, baseFreight: 120, odaCharge: 0, totalFreight: 120, chargeableWeight: 10 };
const PRICING = {
  chargeBreakup: { freight: 0, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, gstAmount: 0,
    discount: 0, roundOff: 0, netAmount: 0, applicableCharges: 0, applicableChargeLines: [] }
};

function setup<T>(type: Type<T>, branchType: string, shipment: object = {}, data: object = {}) {
  /** b1 is the branch under test; b2 is a CP, to switch to. */
  const branchId = signal('b1');
  const create = vi.fn(() => of({ id: 's1', shipmentNumber: 'N1' }));
  const update = vi.fn(() => of({}));
  TestBed.configureTestingModule({
    imports: [type],
    providers: [
      provideRouter([{ path: '**', children: [] }]), // booking and saving navigate away
      { provide: ActivatedRoute, useValue: { snapshot: { data, queryParamMap: { get: () => null }, paramMap: { get: () => 's1' } } } },
      { provide: AuthService, useValue: { hasRole: () => false, hasAnyRole: () => false, user: () => null } },
      { provide: PermissionService, useValue: { can: () => true, hasRole: () => false } },
      { provide: ActingBranchService, useValue: { effectiveId: branchId, canAct: () => false } },
      { provide: BreadcrumbService, useValue: { set: vi.fn() } },
      { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
      { provide: BusinessCustomerService, useValue: { businessCustomers: () => of({ content: [] }) } },
      { provide: CustomerService, useValue: { list: () => of({ content: [] }) } },
      { provide: MasterDataService, useValue: {
        options: () => of([]), serviceTypeDirectory: () => of([]), list: () => of({ content: [] }), pincodeAreas: () => of([]),
        branchDirectory: () => of([{ id: 'b1', branchType }, { id: 'b2', branchType: 'CP' }])
      } },
      { provide: SettingsService, useValue: { get: () => of({}) } },
      { provide: CompanyProfileService, useValue: {} },
      { provide: ShipmentService, useValue: {
        create, update, preview: () => of(PRICING), get: () => of(shipment), charges: () => of({}), uploadImage: () => of({})
      } },
      { provide: EwayBillService, useValue: {} },
      { provide: PickupService, useValue: {} },
      { provide: BusDepotService, useValue: {} },
      { provide: ShipmentPrintDataService, useValue: { buildMany: () => of([]) } },
      { provide: FreightCalculationService, useValue: { calculate: () => of(FREIGHT) } },
      { provide: BranchService, useValue: { getSilently: () => of({ id: 'b1', rateType: 'PER_KG' }) } }
    ]
  }).overrideComponent(type as Type<unknown>, {
    remove: { imports: [ActAsBranch, ItemEntryGrid, ChargeSummary, VoiceMicButton, UiAutocomplete, UiSelect,
      UiButton, UiCard, BusCrossingEditor] },
    add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
  });
  const fixture = TestBed.createComponent(type);
  fixture.detectChanges();
  const el = fixture.nativeElement as HTMLElement;
  const radios = () => Array.from(el.querySelectorAll<HTMLInputElement>('.booked-at input[type="radio"]'));
  const pickCustomer = () => { radios()[1].click(); fixture.detectChanges(); };
  return { fixture, el, radios, pickCustomer, branchId, create, update, screen: fixture.componentInstance as any };
}

const sentBody = (fn: ReturnType<typeof vi.fn>, arg = 0) => (fn.mock.calls[0] as unknown as Record<string, unknown>[])[arg];

describe('isAwaitingPickup', () => {
  it('is true only for a customer booking not yet received at the hub', () => {
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER', pickupReceivedAt: null })).toBe(true);
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER' })).toBe(true);
    expect(isAwaitingPickup({ bookedAt: 'CUSTOMER', pickupReceivedAt: '2027-01-01T10:00:00Z' })).toBe(false);
    expect(isAwaitingPickup({ bookedAt: 'HUB', pickupReceivedAt: null })).toBe(false);
    expect(isAwaitingPickup({})).toBe(false);
  });
});

describe('Booked at on the booking screens', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  /** Fills what book() needs and books. */
  function book({ fixture, screen }: { fixture: { detectChanges(): void }; screen: any }) {
    screen.form.patchValue({ senderName: 'A', senderAddress: 'Addr', senderContact: '9876543210',
      receiverName: 'B', receiverAddress: 'Addr', receiverContact: '9876543210', serviceTypeId: 's1',
      paymentModeId: 'p1', declaredValue: 100 });
    screen.rawPricing.set(PRICING);
    screen.freightCalc.set(FREIGHT);
    screen.book();
    fixture.detectChanges();
  }

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    const screenType = type as Type<ShipmentCreate>;

    it(`${name} offers no choice to a branch that is not a hub, and sends none`, () => {
      const s = setup(screenType, 'CP');
      expect(s.el.querySelector('.booked-at')).toBeNull();
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBeUndefined();
    });

    it(`${name} shows Booked at with Hub picked for a hub`, () => {
      const s = setup(screenType, 'HUB');
      expect(s.el.querySelector('.booked-at')!.textContent).toContain('Booked at');
      expect(s.radios().map((r) => r.parentElement!.textContent!.trim())).toEqual(['Hub', 'Customer']);
      expect(s.radios()[0].checked).toBe(true);
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBe('HUB');
    });

    it(`${name} books at the customer when picked`, () => {
      const s = setup(screenType, 'HUB');
      s.pickCustomer();
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBe('CUSTOMER');
    });

    it(`${name} drops a Customer pick when the acting branch switches to a non-hub`, () => {
      const s = setup(screenType, 'HUB');
      s.pickCustomer();
      s.branchId.set('b2');
      s.fixture.detectChanges();
      expect(s.el.querySelector('.booked-at')).toBeNull();
      expect(s.screen.form.get('bookedAt').value).toBe('HUB');
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBeUndefined();
    });

    it(`${name} never offers or sends Customer on MSRTC booking`, () => {
      const s = setup(screenType, 'HUB', {}, { flowType: 'MSRTC' });
      expect(s.el.querySelector('.booked-at')).toBeNull();
      s.screen.form.get('bookedAt').setValue('CUSTOMER');
      s.screen.msrtcPickedBranch.set('b2');
      book(s);
      expect(s.create).toHaveBeenCalled();
      expect(sentBody(s.create)['bookedAt']).toBeUndefined();
    });
  }

  describe('Instant Booking', () => {
    function book(s: ReturnType<typeof setup<QuickBooking>>) {
      const q = s.screen;
      q.clientId.set('c1'); q.consignor.set('Acme'); q.senderPincode.set('411001'); q.weight.set('2');
      q.consignee.set('B'); q.receiverPincode.set('440001'); q.address.set('Addr'); q.phone.set('9876543210');
      q.declared.set('100'); q.serviceId.set('s1'); q.paymentModeId = 'p1';
      q.book(false);
    }

    it('offers no choice to a branch that is not a hub', () => {
      const s = setup(QuickBooking, 'CP');
      expect(s.el.querySelector('.booked-at')).toBeNull();
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBeUndefined();
    });

    it('defaults to Hub, sends Customer when picked and keeps it for the next parcel', () => {
      const s = setup(QuickBooking, 'HUB');
      expect(s.radios()[0].checked).toBe(true);
      s.pickCustomer();
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBe('CUSTOMER');
      s.fixture.detectChanges();
      expect(s.radios()[1].checked).toBe(true);
    });

    it('drops a Customer pick when the acting branch switches to a non-hub', () => {
      const s = setup(QuickBooking, 'HUB');
      s.pickCustomer();
      s.branchId.set('b2');
      s.fixture.detectChanges();
      expect(s.el.querySelector('.booked-at')).toBeNull();
      expect(s.screen.bookedAt()).toBe('HUB');
      book(s);
      expect(sentBody(s.create)['bookedAt']).toBeUndefined();
    });
  });
});

describe('Booked at on Edit Shipment', () => {
  const SHIPMENT = {
    id: 's1', version: 1, shipmentNumber: 'N1', status: 'BOOKED', bookingBranchId: 'b1', items: [], manifestId: null,
    bookedAt: 'CUSTOMER', senderName: 'A', senderAddress: 'Addr', senderContact: '9876543210',
    receiverName: 'B', receiverAddress: 'Addr', receiverContact: '9876543210', serviceTypeId: 's1', paymentModeId: 'p1',
    declaredValue: 100, numberOfPackages: 1
  };

  function edit(extra: object = {}, branchType = 'HUB') {
    const s = setup(ShipmentEdit, branchType, { ...SHIPMENT, ...extra });
    const save = () => {
      s.screen.items.set([{ itemName: 'x', quantity: 1, weight: 1 }]);
      s.screen.weight.set({ actual: 1, volumetric: 0, chargeable: 1 });
      s.screen.save();
      return sentBody(s.update, 1);
    };
    return { ...s, save };
  }

  it('can be changed while Booked and on no manifest', () => {
    const s = edit();
    expect(s.radios().map((r) => r.disabled)).toEqual([false, false]);
    expect(s.radios()[1].checked).toBe(true);
    s.radios()[0].click();
    expect(s.save()['bookedAt']).toBe('HUB');
  });

  for (const [why, extra] of [['past Booked', { status: 'IN_TRANSIT' }], ['on a manifest', { manifestId: 'm1' }]] as const) {
    it(`is disabled once ${why}, and the stored value is still sent`, () => {
      const s = edit(extra);
      expect(s.radios().map((r) => r.disabled)).toEqual([true, true]);
      expect(s.save()['bookedAt']).toBe('CUSTOMER');
    });
  }

  it('is not offered on an MSRTC shipment', () => {
    const s = edit({ bookedAt: 'HUB', flowType: 'MSRTC' });
    expect(s.el.querySelector('.booked-at')).toBeNull();
  });

  it('is not offered on a booking of a branch that is not a hub', () => {
    const s = edit({ bookedAt: 'HUB' }, 'CP');
    expect(s.el.querySelector('.booked-at')).toBeNull();
    expect(s.save()['bookedAt']).toBe('HUB');
  });
});

describe('ShipmentTable — At customer badge', () => {
  it('marks only the rows still awaiting pickup', () => {
    TestBed.configureTestingModule({ imports: [ShipmentTable], providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(ShipmentTable);
    const row = (id: string, extra: Partial<Shipment>) => ({
      id, shipmentNumber: `PUN-${id}`, bookingBranchId: 'b1', status: 'BOOKED', paymentModeId: 'p1', ...extra
    }) as unknown as Shipment;
    fixture.componentRef.setInput('rows', [
      row('1', { bookedAt: 'CUSTOMER', pickupReceivedAt: null }),
      row('2', { bookedAt: 'CUSTOMER', pickupReceivedAt: '2027-01-01T10:00:00Z' }),
      row('3', { bookedAt: 'HUB' })
    ]);
    fixture.componentRef.setInput('perms', {});
    fixture.detectChanges();
    const badges = (fixture.nativeElement as HTMLElement).querySelectorAll('.at-customer');
    expect(badges.length).toBe(1);
    expect(badges[0].textContent).toContain('At customer');
  });
});
