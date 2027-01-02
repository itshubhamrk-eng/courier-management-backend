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
      { provide: SettingsService, useValue: { get: () => of({ ewayBill: { ewayBillMandatoryValue: 49000 } }) } },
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

const sentBody = (fn: ReturnType<typeof vi.fn>) => (fn.mock.calls[0] as unknown as any[])[0];

/** Owner request 2027-01-02: every invoice carries its own E-Way Bill No, required over the
 *  company's E-Way Bill limit (₹49,000 here), optional below it. */
describe('E-Way Bill No per invoice', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  describe('Instant Booking', () => {
    const ewayInput = (el: HTMLElement, n = 1) => el.querySelector<HTMLInputElement>(`input[aria-label="E-Way Bill No ${n}"]`);

    function fill(q: any) {
      q.clientId.set('c1'); q.consignor.set('Acme'); q.senderPincode.set('411001'); q.weight.set('2');
      q.consignee.set('B'); q.receiverPincode.set('440001'); q.address.set('Addr'); q.phone.set('9876543210');
      q.serviceId.set('s1'); q.paymentModeId = 'p1';
    }

    it('each invoice row has a third input, E-Way Bill No, on its own line', () => {
      const s = setup(QuickBooking, 'CP');
      s.screen.addInvoice();
      s.fixture.detectChanges();
      const input = ewayInput(s.el)!;
      expect(input).not.toBeNull();
      expect(input.maxLength).toBe(14);
      expect(input.inputMode).toBe('numeric');
      expect(input.parentElement!.classList).toContain('inv-eway');
      expect(ewayInput(s.el, 2)).not.toBeNull();
    });

    it('is optional below the limit and required once that invoice is over it', () => {
      const s = setup(QuickBooking, 'CP');
      s.screen.setInvoice(0, 'no', 'INV-001');
      s.screen.setInvoice(0, 'value', '1000');
      s.fixture.detectChanges();
      expect(ewayInput(s.el)!.required).toBe(false);
      expect(ewayInput(s.el)!.placeholder).toBe('E-Way Bill No');
      expect(s.screen.gstReason()).toBeNull();

      s.screen.setInvoice(0, 'value', '62000');
      s.fixture.detectChanges();
      expect(ewayInput(s.el)!.required).toBe(true);
      expect(ewayInput(s.el)!.placeholder).toBe('E-Way Bill No *');
      expect(s.screen.gstReason()).toBe('Invoice INV-001 is ₹62,000: enter its E-Way Bill No.');
    });

    it('shows an inline error for a wrong length', () => {
      const s = setup(QuickBooking, 'CP');
      s.screen.setInvoice(0, 'no', 'INV-001');
      s.screen.setInvoice(0, 'eway', '12345');
      s.fixture.detectChanges();
      expect(s.el.querySelector('.inv-err')!.textContent).toContain('12 or 14 digits');
      s.screen.setInvoice(0, 'eway', '331000123456');
      s.fixture.detectChanges();
      expect(s.el.querySelector('.inv-err')).toBeNull();
    });

    it('sends each invoice\'s number as gst.invoices[].ewayBillNumber', () => {
      const s = setup(QuickBooking, 'CP');
      fill(s.screen);
      s.screen.setInvoice(0, 'no', 'INV-001');
      s.screen.setInvoice(0, 'value', '100');
      s.screen.setInvoice(0, 'eway', '331000123456');
      s.screen.addInvoice();
      s.screen.setInvoice(1, 'no', 'INV-002');
      s.screen.setInvoice(1, 'value', '50');
      s.screen.book(false);
      expect(sentBody(s.create).gst.invoices).toEqual([
        { invoiceNumber: 'INV-001', invoiceDate: expect.anything(), invoiceValue: 100, ewayBillNumber: '331000123456' },
        { invoiceNumber: 'INV-002', invoiceDate: expect.anything(), invoiceValue: 50 }
      ]);
    });
  });

  describe('Consignment Booking', () => {
    const ewayInput = (el: HTMLElement) => el.querySelector<HTMLInputElement>('input[aria-label="E-Way Bill No"]');

    function book({ fixture, screen }: { fixture: { detectChanges(): void }; screen: any }) {
      screen.form.patchValue({ senderName: 'A', senderAddress: 'Addr', senderContact: '9876543210',
        receiverName: 'B', receiverAddress: 'Addr', receiverContact: '9876543210', serviceTypeId: 's1',
        paymentModeId: 'p1' });
      screen.rawPricing.set(PRICING);
      screen.freightCalc.set(FREIGHT);
      screen.book();
      fixture.detectChanges();
    }

    it('has E-Way Bill No beside Invoice No and Value, required once the invoice is over the limit', () => {
      const s = setup(ConsignmentBooking as Type<ShipmentCreate>, 'CP');
      s.screen.form.patchValue({ ewayBillInvoiceNumber: 'INV-001', declaredValue: 1000 });
      s.fixture.detectChanges();
      expect(ewayInput(s.el)).not.toBeNull();
      expect(ewayInput(s.el)!.required).toBe(false);
      expect(ewayInput(s.el)!.placeholder).toBe('E-Way Bill No');

      s.screen.form.patchValue({ declaredValue: 62000 });
      s.fixture.detectChanges();
      expect(ewayInput(s.el)!.required).toBe(true);
      expect(ewayInput(s.el)!.placeholder).toBe('E-Way Bill No *');
      expect(s.screen.ewayBillReason()).toBe('Invoice INV-001 is ₹62,000: enter its E-Way Bill No.');
    });

    it('shows an inline error for a wrong length', () => {
      const s = setup(ConsignmentBooking as Type<ShipmentCreate>, 'CP');
      s.screen.form.patchValue({ ewayBillNumber: '12345' });
      s.fixture.detectChanges();
      expect(s.el.querySelector('.f__err')!.textContent).toContain('12 or 14 digits');
    });

    it('sends the number with the booking, over the limit and (typed) below it', () => {
      const over = setup(ConsignmentBooking as Type<ShipmentCreate>, 'CP');
      over.screen.form.patchValue({ ewayBillInvoiceNumber: 'INV-001', declaredValue: 62000, ewayBillNumber: '331000123456' });
      book(over);
      expect(sentBody(over.create).ewayBill).toMatchObject({ ewayBillNumber: '331000123456', invoiceNumber: 'INV-001' });
      expect(sentBody(over.create).invoiceNumber).toBe('INV-001');
    });

    it('refuses to book over the limit without the number', () => {
      const s = setup(ConsignmentBooking as Type<ShipmentCreate>, 'CP');
      s.screen.form.patchValue({ ewayBillInvoiceNumber: 'INV-001', declaredValue: 62000 });
      book(s);
      expect(s.create).not.toHaveBeenCalled();
    });

    it('a number typed below the limit is sent too', () => {
      const s = setup(ConsignmentBooking as Type<ShipmentCreate>, 'CP');
      s.screen.form.patchValue({ ewayBillInvoiceNumber: 'INV-002', declaredValue: 1000 });
      s.screen.form.patchValue({ ewayBillNumber: '331000123456' });
      book(s);
      expect(sentBody(s.create).ewayBill).toMatchObject({ ewayBillNumber: '331000123456', invoiceNumber: 'INV-002' });
    });
  });
});
