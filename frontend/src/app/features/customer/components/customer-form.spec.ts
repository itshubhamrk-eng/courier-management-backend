import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { PermissionService } from '@core/auth/permission.service';
import { CreateCustomerRequest } from '@core/models/customer.model';
import { CustomerForm } from './customer-form';

/**
 * The GST-mandatory-for-BUSINESS rule mirrors the server's `Customer.applyInvariants()` —
 * this is the client-side half of it, so the error surfaces before the round-trip.
 */
describe('CustomerForm — GST is mandatory only for a TBB customer', () => {
  let fixture: ComponentFixture<CustomerForm>;
  let form: CustomerForm;

  const group = () => (form as unknown as { form: { patchValue: (v: object) => void; get: (n: string) => { valid: boolean } } }).form;

  const emitted = (): CreateCustomerRequest | undefined => {
    let body: CreateCustomerRequest | undefined;
    fixture.componentInstance.saved.subscribe((b) => (body = b as CreateCustomerRequest));
    (form as unknown as { submit: () => void }).submit();
    return body;
  };

  let isAdmin = true;
  let granted: string[] = [];

  beforeEach(() => {
    isAdmin = true;
    granted = [];
    TestBed.configureTestingModule({
      imports: [CustomerForm],
      providers: [provideNoopAnimations(), { provide: PermissionService, useValue: {
        hasRole: () => isAdmin, hasPermission: (code: string) => granted.includes(code) } }]
    });
    fixture = TestBed.createComponent(CustomerForm);
    fixture.componentRef.setInput('mode', 'create');
    form = fixture.componentInstance;
    fixture.detectChanges();

    group().patchValue({
      firstName: 'Asha', lastName: 'Shah', mobile: '9876543210'
    });
  });

  it('accepts an individual customer with no GST', () => {
    group().patchValue({ customerType: 'INDIVIDUAL' });
    fixture.detectChanges();

    const body = emitted();
    expect(body).toBeDefined();
    expect(body!.gstNumber).toBeNull();
  });

  it('refuses to submit a TBB customer with a blank GST', () => {
    group().patchValue({ customerType: 'BUSINESS' });
    fixture.detectChanges();

    expect(emitted()).toBeUndefined();
  });

  it('accepts a TBB customer once a valid GSTIN is supplied, uppercased', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27abcde1234f1z5' });
    fixture.detectChanges();

    const body = emitted();
    expect(body).toBeDefined();
    expect(body!.gstNumber).toBe('27ABCDE1234F1Z5');
  });

  it('sends the minimum chargeable weight, and null when left blank', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27AAPFU0939F1ZV', minChargeableWeightKg: 5 });
    expect(emitted()?.minChargeableWeightKg).toBe(5);

    group().patchValue({ minChargeableWeightKg: '' });
    expect(emitted()?.minChargeableWeightKg).toBeNull();
  });

  it('refuses a negative minimum chargeable weight', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27AAPFU0939F1ZV', minChargeableWeightKg: -1 });
    expect(emitted()).toBeUndefined();
  });

  it('shows the company default in the minimum chargeable weight hint', () => {
    group().patchValue({ customerType: 'BUSINESS' });
    fixture.componentRef.setInput('companyMinWeightKg', 15);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Minimum chargeable weight (kg)');
    const input = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('input[placeholder*="company default"]');
    expect(input?.placeholder).toBe('Empty = company default (15 kg)');
  });

  it('generates no code client-side — a blank customerCode is sent as null', () => {
    group().patchValue({ customerType: 'INDIVIDUAL' });
    fixture.detectChanges();

    expect(emitted()!.customerCode).toBeNull();
  });
  it('sends the picked parent for a TBB customer and none for an individual', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27AAPFU0939F1ZV', parentCustomerId: 'p-1' });
    expect(emitted()?.parentCustomerId).toBe('p-1');

    group().patchValue({ customerType: 'INDIVIDUAL' });
    expect(emitted()?.parentCustomerId).toBeNull();
  });

  it('sends rateType PER_BOX when chosen', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27AAPFU0939F1ZV', rateType: 'PER_BOX' });
    expect(emitted()?.rateType).toBe('PER_BOX');

    // The select is for business customers only: an individual is never priced per box.
    group().patchValue({ customerType: 'INDIVIDUAL' });
    expect(emitted()?.rateType).toBe('PER_KG');
  });

  /** The form re-created in edit mode for a per-box customer, so the access stubs apply. */
  const editPerBox = () => {
    fixture = TestBed.createComponent(CustomerForm);
    fixture.componentRef.setInput('mode', 'edit');
    fixture.componentRef.setInput('customer', {
      id: 'c1', customerType: 'BUSINESS', firstName: 'Asha', lastName: 'Shah', mobile: '9876543210',
      gstNumber: '27AAPFU0939F1ZV', rateType: 'PER_BOX', version: 1
    });
    form = fixture.componentInstance;
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).querySelectorAll('app-select');
  };
  const rateTypeInput = () => Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('app-select'))
    .find((s) => s.textContent?.includes('Rate type'))!.querySelector('input')!;

  it('shows the rate type but disables it for someone who may not change rates', () => {
    isAdmin = false;
    editPerBox();
    expect(rateTypeInput().disabled).toBe(true);
    // The disabled value still goes with the save, so the server sees no change.
    expect(emitted()?.rateType).toBe('PER_BOX');
  });

  it('enables the rate type for a company admin or a holder of CUSTOMER_RATE_UPDATE', () => {
    editPerBox();
    expect(rateTypeInput().disabled).toBe(false);

    isAdmin = false;
    granted = ['CUSTOMER_RATE_UPDATE'];
    editPerBox();
    expect(rateTypeInput().disabled).toBe(false);
  });

  it('defaults to PER_KG', () => {
    group().patchValue({ customerType: 'BUSINESS', gstNumber: '27AAPFU0939F1ZV' });
    expect(emitted()?.rateType).toBe('PER_KG');
  });
});
