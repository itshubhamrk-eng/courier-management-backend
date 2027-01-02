import { CUSTOM_ELEMENTS_SCHEMA, Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';
import { Mock, afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { CustomerRateType } from '@core/models/customer.model';
import { BusDepotService } from '@features/bus-depot/bus-depot.service';
import { BusCrossingEditor } from '@features/bus-depot/bus-crossing-editor';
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
import { VoiceMicButton } from './components/voice-mic-button';
import { ConsignmentBooking } from './consignment-booking';
import { EwayBillService } from './eway-bill.service';
import { FreightCalculationService } from './freight-calculation.service';
import { ShipmentCreate } from './shipment-create';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentService } from './shipment.service';

const BOX_RESULT = {
  rateSource: 'CUSTOMER_BOX', boxes: 3, ratePerBox: 300, baseFreight: 900, odaCharge: 0,
  totalFreight: 900, chargeableWeight: 10, destinationCityName: 'Nagpur'
};
const CP_BOX_RESULT = {
  rateSource: 'CP_BOX', boxes: 3, ratePerBox: 150, baseFreight: 450, odaCharge: 0,
  totalFreight: 450, chargeableWeight: 10, destinationCityName: 'Nagpur'
};
const KG_RESULT = {
  rateSource: 'STATION_DISTRICT', ratePerKg: 12, baseFreight: 120, odaCharge: 0,
  totalFreight: 120, chargeableWeight: 10, destinationCityName: 'Nagpur'
};
/** A TBB customer's lane as the server sends it to anyone but Company Admin: no amounts. */
const HIDDEN_RESULT = {
  chargesHidden: true, rateSource: 'CUSTOMER_ZONE', customerZoneName: 'Zone A', ratePerKg: null,
  baseFreight: null, odaCharge: null, totalFreight: null, customerExtraCharges: null, customerCharges: null,
  chargeableWeight: 10, destinationCityName: 'Nagpur'
};
const HIDDEN_PRICING = { chargesHidden: true, chargeBreakup: null };
const PRICING = {
  chargeBreakup: { freight: 0, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, gstAmount: 0,
    discount: 0, roundOff: 0, netAmount: 0, applicableCharges: 0, applicableChargeLines: [] }
};

interface Screen {
  form: { get(n: string): { value: unknown; setValue(v: unknown): void } };
  businessCustomerOptions: { set(v: unknown): void };
  businessCustomerCtl: { setValue(v: string): void };
  onWeight(w: { actual: number; volumetric: number; chargeable: number }): void;
  onPackages(n: number): void;
}

describe('Booking screens — a per-box TBB customer', () => {
  let calculate: Mock<(r: unknown) => Observable<object>>;
  /** The booking branch's own record; a per-kg CP unless a test says otherwise. */
  let bookingBranch: Observable<object>;
  beforeEach(() => { bookingBranch = of({ id: 'b1', branchType: 'CP', rateType: 'PER_KG' }); });

  let pricing: object = PRICING;
  beforeEach(() => { pricing = PRICING; });

  function create<T>(type: Type<T>, rateType: CustomerRateType = 'PER_BOX', result: object = BOX_RESULT,
      customerRecord?: Observable<object>) {
    calculate = vi.fn(() => of(result));
    TestBed.configureTestingModule({
      imports: [type],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {}, queryParamMap: { get: () => null } } } },
        { provide: AuthService, useValue: { hasRole: () => false, hasAnyRole: () => false, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true, hasRole: () => false } },
        { provide: ActingBranchService, useValue: { effectiveId: () => 'b1', canAct: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: BusinessCustomerService, useValue: { businessCustomers: () => of({ content: [] }) } },
        { provide: CustomerService, useValue: {
          list: () => of({ content: [] }),
          get: () => customerRecord
            ?? of({ id: 'c1', displayName: 'Acme', mobile: '9876543210', rateType, addresses: [] })
        } },
        { provide: MasterDataService, useValue: {
          options: () => of([]), serviceTypeDirectory: () => of([]), branchDirectory: () => of([]),
          list: () => of({ content: [] }), pincodeAreas: () => of([])
        } },
        { provide: SettingsService, useValue: { get: () => of({}) } },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentService, useValue: { preview: () => of(pricing) } },
        { provide: EwayBillService, useValue: {} },
        { provide: PickupService, useValue: {} },
        { provide: BusDepotService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: FreightCalculationService, useValue: { calculate: (r: unknown) => calculate(r) } },
        { provide: BranchService, useValue: { getSilently: () => bookingBranch } }
      ]
    }).overrideComponent(type as Type<unknown>, {
      remove: { imports: [ActAsBranch, ItemEntryGrid, ChargeSummary, VoiceMicButton, UiAutocomplete, UiSelect,
        UiButton, UiCard, BusCrossingEditor] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const fixture = TestBed.createComponent(type);
    fixture.detectChanges();
    const screen = fixture.componentInstance as unknown as Screen;
    const settle = () => vi.advanceTimersByTime(600);
    const pickCustomer = () => {
      screen.businessCustomerOptions.set([{ value: 'c1', label: 'Acme' }]);
      screen.businessCustomerCtl.setValue('c1');
    };
    const fillLane = () => {
      screen.form.get('deliveryPincode').setValue('440001');
      settle(); // the pincode's own area lookup answers first, clearing any earlier Area
      screen.form.get('destinationAreaId').setValue('a1');
      screen.onWeight({ actual: 10, volumetric: 0, chargeable: 10 });
    };
    return { fixture, screen, settle, pickCustomer, fillLane, el: fixture.nativeElement as HTMLElement };
  }

  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('freight request carries numberOfPackages', () => {
    const { screen, settle, pickCustomer, fillLane } = create(ShipmentCreate);
    pickCustomer();
    screen.onPackages(3);
    fillLane();
    settle();

    expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({ businessCustomerId: 'c1', numberOfPackages: 3 }));
  });

  it('changing packages recalculates freight for a per-box customer', () => {
    const { screen, settle, pickCustomer, fillLane } = create(ShipmentCreate);
    pickCustomer();
    fillLane();
    settle();
    calculate.mockClear();

    screen.onPackages(5);
    settle();
    expect(calculate).toHaveBeenCalledTimes(1);
    expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({ numberOfPackages: 5 }));

    screen.onPackages(5);
    settle();
    expect(calculate).toHaveBeenCalledTimes(1);
  });

  it('changing packages leaves a per-KG customer\'s freight alone', () => {
    const { screen, settle, pickCustomer, fillLane } = create(ShipmentCreate, 'PER_KG', KG_RESULT);
    pickCustomer();
    fillLane();
    settle();
    calculate.mockClear();

    screen.onPackages(5);
    settle();
    expect(calculate).not.toHaveBeenCalled();
  });

  it('recalculates a shown box price when packages change before the rate type has loaded', () => {
    // The customer's own record never answers: only the freight result says it is per box.
    const { screen, settle, pickCustomer, fillLane } = create(ShipmentCreate, 'PER_BOX', BOX_RESULT, new Subject());
    pickCustomer();
    fillLane();
    settle();
    calculate.mockClear();

    screen.onPackages(5);
    settle();
    expect(calculate).toHaveBeenCalledTimes(1);
    expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({ numberOfPackages: 5 }));
  });

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    it(`${name} shows the box label instead of the Rate/KG input`, () => {
      const { fixture, screen, settle, pickCustomer, fillLane, el } = create(type as Type<ShipmentCreate>);
      pickCustomer(); // Consignment Booking shows the typed Rate/KG until a TBB customer is picked
      screen.form.get('serviceTypeId').setValue('s1');
      screen.form.get('paymentModeId').setValue('p1');
      fillLane();
      settle();
      fixture.detectChanges();

      expect(el.textContent).toContain('3 box(es) × ₹300');
      expect(el.textContent).not.toContain('Rate / KG');
      expect(el.textContent).not.toMatch(/NaN|undefined/);
      const summary = el.querySelector('app-charge-summary') as unknown as { freightEditable?: boolean };
      expect(summary.freightEditable).toBeFalsy();
    });
  }

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    it(`${name} hides a TBB booking's charges the server left out, and says only Company Admin sees them`, () => {
      pricing = HIDDEN_PRICING;
      const { fixture, screen, settle, pickCustomer, fillLane, el } = create(type as Type<ShipmentCreate>, 'PER_KG', HIDDEN_RESULT);
      pickCustomer();
      screen.form.get('serviceTypeId').setValue('s1');
      screen.form.get('paymentModeId').setValue('p1');
      fillLane();
      settle();
      fixture.detectChanges();

      expect(el.textContent).toContain('shown to Company Admin only');
      const block = el.querySelector(type === ShipmentCreate ? '.sum__body' : 'app-charge-summary')
        ?.closest('[hidden]');
      expect(block).not.toBeNull();
      expect(el.textContent).not.toMatch(/NaN/);
      expect((screen as unknown as { chargesHiddenByServer(): boolean }).chargesHiddenByServer()).toBe(true);
    });
  }

  /** A TBB customer with no rate on this lane: the server answers 200 with zero money. */
  const NO_RATE_RESULT = { ...KG_RESULT, rateNotSet: true, ratePerKg: 0, baseFreight: 0, totalFreight: 0 };
  const NO_RATE_NOTE = 'it will be booked as Rate Not Setup and priced automatically once the rate is added';
  const bookButton = (el: HTMLElement) =>
    Array.from(el.querySelectorAll('app-button')).find((b) => /Book Shipment|Save Consignment/.test(b.textContent ?? '')) as unknown as { disabled: boolean };

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    for (const hidden of [false, true]) {
      it(`${name} books a TBB customer with no rate as Rate Not Setup${hidden ? ' (non-admin)' : ''}`, () => {
        pricing = hidden ? { ...HIDDEN_PRICING, rateNotSet: true } : { ...PRICING, rateNotSet: true };
        const { fixture, screen, settle, pickCustomer, fillLane, el } = create(type as Type<ShipmentCreate>, 'PER_KG',
          hidden ? { ...HIDDEN_RESULT, rateNotSet: true } : NO_RATE_RESULT);
        (screen as unknown as { paymentModeOptions: { set(v: unknown): void } }).paymentModeOptions
          .set([{ value: 'p1', label: 'Credit (TBB)' }]);
        pickCustomer();
        screen.form.get('serviceTypeId').setValue('s1');
        screen.form.get('paymentModeId').setValue('p1');
        fillLane();
        settle();
        fixture.detectChanges();

        expect(el.textContent).toContain(NO_RATE_NOTE);
        if (hidden) expect(el.textContent).toContain('shown to Company Admin only');
        expect((screen as unknown as { rateNotSetBlocked(): boolean }).rateNotSetBlocked()).toBe(false);
      });
    }

    it(`${name} still blocks a non-TBB booking the server found no rate for`, () => {
      pricing = { ...PRICING, rateNotSet: true };
      const { fixture, screen, settle, pickCustomer, fillLane, el } = create(type as Type<ShipmentCreate>, 'PER_KG', NO_RATE_RESULT);
      (screen as unknown as { paymentModeOptions: { set(v: unknown): void } }).paymentModeOptions
        .set([{ value: 'p1', label: 'Paid (PAID)' }]);
      pickCustomer();
      screen.form.get('serviceTypeId').setValue('s1');
      screen.form.get('paymentModeId').setValue('p1');
      fillLane();
      settle();
      fixture.detectChanges();

      expect(el.textContent).not.toContain(NO_RATE_NOTE);
      expect(el.textContent).toContain('No rate set for this customer on this route');
      expect((screen as unknown as { rateNotSetBlocked(): boolean }).rateNotSetBlocked()).toBe(true);
      expect(bookButton(el).disabled).toBe(true);
    });
  }

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    it(`${name} prefills and floors the item grid at the picked customer's own minimum chargeable weight`, () => {
      const { screen, pickCustomer } = create(type, 'PER_KG', KG_RESULT,
        of({ id: 'c1', displayName: 'Acme', mobile: '9876543210', rateType: 'PER_KG', addresses: [],
          minChargeableWeightKg: 5 }));
      const min = () => (screen as unknown as { effectiveMinWeightKg(): number | null }).effectiveMinWeightKg();
      (screen as unknown as { defaultChargeableWeightKg: { set(v: number): void } }).defaultChargeableWeightKg.set(15);
      expect(min()).toBe(15);

      pickCustomer();
      expect(min()).toBe(5);

      screen.businessCustomerCtl.setValue('');
      expect(min()).toBe(15);
    });

    it.each([[null, 6], [7, 7]])(`${name} weighs volume with the picked customer's CFT (%s -> %s)`, (own, used) => {
      const { screen, pickCustomer } = create(type, 'PER_KG', KG_RESULT,
        of({ id: 'c1', displayName: 'Acme', mobile: '9876543210', rateType: 'PER_KG', addresses: [], cft: own }));
      const cft = () => (screen as unknown as { businessCustomerCft(): number | null }).businessCustomerCft();
      expect(cft()).toBeNull();
      pickCustomer();
      expect(cft()).toBe(used);
      screen.businessCustomerCtl.setValue('');
      expect(cft()).toBeNull();
    });

    it(`${name} keeps the company default for a customer with no minimum of its own`, () => {
      const { screen, pickCustomer } = create(type, 'PER_KG', KG_RESULT);
      (screen as unknown as { defaultChargeableWeightKg: { set(v: number): void } }).defaultChargeableWeightKg.set(15);
      pickCustomer();
      expect((screen as unknown as { effectiveMinWeightKg(): number | null }).effectiveMinWeightKg()).toBe(15);
    });
  }

  it('Shipment Booking leaves a priced booking\'s charges on show (Company Admin view unchanged)', () => {
    const { fixture, screen, settle, pickCustomer, fillLane, el } = create(ShipmentCreate, 'PER_KG', KG_RESULT);
    pickCustomer();
    screen.form.get('serviceTypeId').setValue('s1');
    screen.form.get('paymentModeId').setValue('p1');
    fillLane();
    settle();
    fixture.detectChanges();
    expect(el.textContent).not.toContain('shown to Company Admin only');
    expect(el.querySelector('.sum__body')?.hasAttribute('hidden')).toBe(false);
  });

  describe('a walk-in booking at a per-box CP', () => {
    it('Consignment Booking prices per box without asking for a Rate/KG', () => {
      bookingBranch = of({ id: 'b1', branchType: 'CP', rateType: 'PER_BOX' });
      const { fixture, screen, settle, fillLane, el } = create(ConsignmentBooking as Type<ShipmentCreate>, 'PER_KG', CP_BOX_RESULT);
      screen.form.get('serviceTypeId').setValue('s1');
      screen.form.get('paymentModeId').setValue('p1');
      screen.onPackages(3);
      fillLane();
      settle();
      fixture.detectChanges();

      expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({
        businessCustomerId: null, manualRatePerKg: null, numberOfPackages: 3 }));
      expect(el.textContent).toContain('3 box(es) × ₹150');
      expect(el.textContent).not.toContain('Rate / KG');
      const summary = el.querySelector('app-charge-summary') as unknown as { freightEditable?: boolean };
      expect(summary.freightEditable).toBeFalsy();
    });

    it('Consignment Booking still asks a per-kg CP for the Rate/KG', () => {
      const { fixture, settle, fillLane, el } = create(ConsignmentBooking as Type<ShipmentCreate>, 'PER_KG', KG_RESULT);
      fillLane();
      settle();
      fixture.detectChanges();

      expect(calculate).not.toHaveBeenCalled();
      expect(el.textContent).toContain('Rate / KG');
    });

    it('Consignment Booking learns the CP is per box from the freight result when the branch cannot be read', () => {
      bookingBranch = throwError(() => new Error('404'));
      const { fixture, screen, settle, fillLane, el } = create(ConsignmentBooking as Type<ShipmentCreate>, 'PER_KG', CP_BOX_RESULT);
      (screen as unknown as { manualRatePerKg: { set(v: number): void } }).manualRatePerKg.set(50);
      fillLane();
      settle();
      fixture.detectChanges();
      expect(el.textContent).toContain('3 box(es) × ₹150');
      expect(el.textContent).not.toContain('Rate / KG');

      screen.onPackages(4);
      settle();
      expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({ manualRatePerKg: null, numberOfPackages: 4 }));
    });

    it('Shipment Booking recalculates when packages change and offers no Rate/KG edit', () => {
      bookingBranch = of({ id: 'b1', branchType: 'CP', rateType: 'PER_BOX' });
      const { fixture, screen, settle, fillLane, el } = create(ShipmentCreate, 'PER_KG', CP_BOX_RESULT);
      fillLane();
      settle();
      fixture.detectChanges();
      expect(el.textContent).toContain('3 box(es) × ₹150');
      expect(el.querySelector('.factor-input')).toBeNull();
      calculate.mockClear();

      screen.onPackages(5);
      settle();
      expect(calculate).toHaveBeenCalledTimes(1);
      expect(calculate).toHaveBeenLastCalledWith(expect.objectContaining({ numberOfPackages: 5 }));
    });
  });
});
