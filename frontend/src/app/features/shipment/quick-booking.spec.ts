import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { PermissionService } from '@core/auth/permission.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { CustomerResponse } from '@core/models/customer.model';
import { BusinessCustomerService } from '@features/business-customer/business-customer.service';
import { CustomerService } from '@features/customer/customer.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { SettingsService } from '@features/settings/settings.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { FreightCalculationService } from './freight-calculation.service';
import { QuickBooking } from './quick-booking';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { ShipmentService } from './shipment.service';

const GSTIN_A = '27AAPFU0939F1ZV';
const GSTIN_B = '29AAGCB7383J1Z4';

const customer = (id: string, gstNumber: string | null) =>
  ({ id, displayName: `Client ${id}`, mobile: '9876543210', gstNumber, addresses: [] }) as unknown as CustomerResponse;

describe('QuickBooking consignor GSTIN', () => {
  let answers: Record<string, Observable<CustomerResponse>>;

  function create() {
    TestBed.configureTestingModule({
      imports: [QuickBooking],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {} } } },
        { provide: PermissionService, useValue: { can: () => true } },
        { provide: ActingBranchService, useValue: { effectiveId: () => 'b1', canAct: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: BusinessCustomerService, useValue: {
          businessCustomers: () => of({ content: Object.keys(answers).map((id) => customer(id, null)) })
        } },
        { provide: CustomerService, useValue: { get: (id: string) => answers[id] } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: SettingsService, useValue: { get: () => of({ ewayBill: { ewayBillMandatoryValue: 49000 } }) } },
        { provide: ShipmentService, useValue: {} },
        { provide: FreightCalculationService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
      ],
    }).overrideComponent(QuickBooking, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const fixture = TestBed.createComponent(QuickBooking);
    fixture.detectChanges();
    const screen = fixture.componentInstance as unknown as {
      pickClient(id: string): void; setEway(key: string, v: string): void;
      eway(): { consignorGstin: string }; consignor(): string;
    };
    return { screen, gstin: () => screen.eway().consignorGstin };
  }

  beforeEach(() => {
    answers = {
      a: of(customer('a', GSTIN_A)),
      b: of(customer('b', GSTIN_B)),
      none: of(customer('none', null)),
      broken: throwError(() => new Error('no answer')),
    };
  });

  it('follows the client when another one is picked', () => {
    const { screen, gstin } = create();
    screen.pickClient('a');
    expect(gstin()).toBe(GSTIN_A);
    screen.pickClient('b');
    expect(gstin()).toBe(GSTIN_B);
  });

  it('is cleared when the new client has none, or cannot be loaded', () => {
    const { screen, gstin } = create();
    screen.pickClient('a');
    screen.pickClient('none');
    expect(gstin()).toBe('');
    screen.pickClient('a');
    screen.pickClient('broken');
    expect(gstin()).toBe('');
  });

  it('does not take a late answer about the client picked before', () => {
    const late = new Subject<CustomerResponse>();
    answers['a'] = late;
    const { screen, gstin } = create();
    screen.pickClient('a');
    screen.pickClient('b');
    late.next(customer('a', GSTIN_A));
    expect(gstin()).toBe(GSTIN_B);
    expect(screen.consignor()).toBe('Client b');
  });

  it('keeps a number typed after the client was picked', () => {
    const { screen, gstin } = create();
    screen.pickClient('none');
    screen.setEway('consignorGstin', GSTIN_B);
    expect(gstin()).toBe(GSTIN_B);
  });
});

describe('QuickBooking weight', () => {
  function create() {
    TestBed.configureTestingModule({
      imports: [QuickBooking],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {} } } },
        { provide: PermissionService, useValue: { can: () => true } },
        { provide: ActingBranchService, useValue: { effectiveId: () => 'b1', canAct: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: BusinessCustomerService, useValue: { businessCustomers: () => of({ content: [] }) } },
        { provide: CustomerService, useValue: {} },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: SettingsService, useValue: { get: () => of({}) } },
        { provide: ShipmentService, useValue: {} },
        { provide: FreightCalculationService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
      ],
    }).overrideComponent(QuickBooking, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const fixture = TestBed.createComponent(QuickBooking);
    fixture.detectChanges();
    const box = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('input[aria-label="Weight (kg)"]')!;
    const type = (text: string) => { box.value = text; box.dispatchEvent(new Event('input')); fixture.detectChanges(); };
    const kg = () => (fixture.componentInstance as unknown as { weightKg(): number }).weightKg();
    return { box, type, kg };
  }

  it('is typed in kg and used as typed', () => {
    const { box, type, kg } = create();
    for (const [text, expected] of [['12.5', 12.5], ['12.', 12], ['.25', 0.25], ['0.250', 0.25], ['3', 3], ['', 0], ['.', 0]] as const) {
      type(text);
      expect(box.value).toBe(text);
      expect(kg()).toBe(expected);
    }
  });

  it('keeps the last good weight when the text is not a weight to the gram', () => {
    const { box, type, kg } = create();
    type('12.5');
    for (const bad of ['12.5.1', '1.2345', '123456', '12,5', '-1', 'abc']) {
      type(bad);
      expect(box.value).toBe('12.5');
      expect(kg()).toBe(12.5);
    }
  });
});

describe('QuickBooking minimum chargeable weight', () => {
  function create() {
    TestBed.configureTestingModule({
      imports: [QuickBooking],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { data: {} } } },
        { provide: PermissionService, useValue: { can: () => true } },
        { provide: ActingBranchService, useValue: { effectiveId: () => 'b1', canAct: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } },
        { provide: BusinessCustomerService, useValue: {
          businessCustomers: () => of({ content: [customer('low', null), customer('none', null)] })
        } },
        { provide: CustomerService, useValue: {
          get: (id: string) => of({ ...customer(id, null), minChargeableWeightKg: id === 'low' ? 5 : null })
        } },
        { provide: MasterDataService, useValue: { options: () => of([]), branchDirectory: () => of([]) } },
        { provide: SettingsService, useValue: { get: () => of({ shipment: { defaultChargeableWeightKg: 15 } }) } },
        { provide: ShipmentService, useValue: {} },
        { provide: FreightCalculationService, useValue: {} },
        { provide: ShipmentPrintDataService, useValue: {} },
      ],
    }).overrideComponent(QuickBooking, { remove: { imports: [ActAsBranch] }, add: { schemas: [CUSTOM_ELEMENTS_SCHEMA] } });
    const fixture = TestBed.createComponent(QuickBooking);
    fixture.detectChanges();
    const screen = fixture.componentInstance as unknown as {
      pickClient(id: string): void; weight: { set(v: string): void }; chargeableKg(): number;
    };
    return screen;
  }

  it('uses the picked client\'s own minimum in place of the company default, lower or not set', () => {
    const screen = create();
    screen.weight.set('8');
    expect(screen.chargeableKg()).toBe(15);

    screen.pickClient('low');
    expect(screen.chargeableKg()).toBe(8);
    screen.weight.set('3');
    expect(screen.chargeableKg()).toBe(5);

    screen.pickClient('none');
    expect(screen.chargeableKg()).toBe(15);
  });
});
