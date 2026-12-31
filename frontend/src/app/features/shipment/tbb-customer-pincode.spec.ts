import { CUSTOM_ELEMENTS_SCHEMA, Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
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

const PRICING = {
  chargeBreakup: { freight: 0, fuelCharge: 0, handlingCharge: 0, odaCharge: 0, insuranceCharge: 0, gstAmount: 0,
    discount: 0, roundOff: 0, netAmount: 0, applicableCharges: 0, applicableChargeLines: [] }
};
const HUB_PIN = '411001';
const PICKUP_ADDRESS = { id: 'a1', status: 'ACTIVE', addressUsage: 'PICKUP', isDefaultPickup: true,
  addressLine1: 'Plot 5, MIDC', pincodeId: 'pin-413001' };

interface Screen {
  form: { get(n: string): { value: unknown; setValue(v: unknown): void } };
  businessCustomerOptions: { set(v: unknown): void };
  businessCustomerCtl: { setValue(v: string): void };
}

describe('Booking screens — a TBB customer brings its own pickup pincode, not the hub\'s', () => {
  function create<T>(type: Type<T>, customer: object) {
    TestBed.configureTestingModule({
      imports: [type],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {}, queryParamMap: { get: () => null } } } },
        { provide: AuthService, useValue: { hasRole: () => false, hasAnyRole: () => false, user: () => null } },
        { provide: PermissionService, useValue: { can: () => true } },
        { provide: ActingBranchService, useValue: { effectiveId: () => 'b1', canAct: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: BusinessCustomerService, useValue: { businessCustomers: () => of({ content: [] }) } },
        { provide: CustomerService, useValue: { list: () => of({ content: [] }), get: () => of(customer) } },
        { provide: MasterDataService, useValue: {
          options: () => of([]), serviceTypeDirectory: () => of([]),
          branchDirectory: () => of([{ id: 'b1', postalCode: HUB_PIN }]),
          list: () => of({ content: [] }), pincodeAreas: () => of([]),
          get: (_def: unknown, id: string) => of(id === 'pin-413001' ? { id, code: '413001' } : {})
        } },
        { provide: SettingsService, useValue: { get: () => of({}) } },
        { provide: CompanyProfileService, useValue: {} },
        { provide: ShipmentService, useValue: { preview: () => of(PRICING) } },
        { provide: EwayBillService, useValue: {} },
        { provide: PickupService, useValue: {} },
        { provide: BusDepotService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
        { provide: FreightCalculationService, useValue: { calculate: () => of({}) } },
        { provide: BranchService, useValue: { getSilently: () => of({ id: 'b1', branchType: 'HUB', rateType: 'PER_KG' }) } }
      ]
    }).overrideComponent(type as Type<unknown>, {
      remove: { imports: [ActAsBranch, ItemEntryGrid, ChargeSummary, VoiceMicButton, UiAutocomplete, UiSelect,
        UiButton, UiCard, BusCrossingEditor] },
      add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] }
    });
    const fixture = TestBed.createComponent(type);
    fixture.detectChanges();
    const screen = fixture.componentInstance as unknown as Screen;
    const pick = (id: string) => {
      screen.businessCustomerOptions.set([{ value: 'c1', label: 'Acme' }]);
      screen.businessCustomerCtl.setValue(id);
    };
    return { screen, pick, pin: () => screen.form.get('pickupPincode').value };
  }

  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  for (const [name, type] of [['Shipment Booking', ShipmentCreate], ['Consignment Booking', ConsignmentBooking]] as const) {
    it(`${name}: starts on the hub pincode`, () => {
      const { pin } = create(type as Type<unknown>, { id: 'c1', displayName: 'Acme', addresses: [] });
      expect(pin()).toBe(HUB_PIN);
    });

    it(`${name}: picking a TBB customer puts its pickup address pincode in place of the hub's`, () => {
      const { pick, pin } = create(type as Type<unknown>,
        { id: 'c1', displayName: 'Acme', addresses: [PICKUP_ADDRESS], billingPincode: '400001' });
      pick('c1');
      expect(pin()).toBe('413001');
    });

    it(`${name}: a TBB customer with no pickup address uses its billing pincode`, () => {
      const { pick, pin } = create(type as Type<unknown>,
        { id: 'c1', displayName: 'Acme', addresses: [], billingPincode: '400001' });
      pick('c1');
      expect(pin()).toBe('400001');
    });

    it(`${name}: clearing the TBB customer puts the hub pincode back`, () => {
      const { pick, pin } = create(type as Type<unknown>,
        { id: 'c1', displayName: 'Acme', addresses: [], billingPincode: '400001' });
      pick('c1');
      pick('');
      expect(pin()).toBe(HUB_PIN);
    });
  }
});
