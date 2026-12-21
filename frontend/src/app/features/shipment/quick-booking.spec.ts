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
