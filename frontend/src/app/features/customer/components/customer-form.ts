import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import {
  AbstractControl, FormBuilder, FormControl, FormGroup, ReactiveFormsModule, ValidationErrors,
  Validators
} from '@angular/forms';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { CatchAllRateCards } from '@features/business-customer/catch-all-rate-cards';
import { MatCheckboxModule } from '@angular/material/checkbox';
import {
  BILLING_FREQUENCIES, BILLING_FREQUENCY_LABELS, BillingFrequency, CUSTOMER_PAYMENT_MODES, CUSTOMER_TYPES,
  CreateCustomerRequest, CustomerPaymentMode, CustomerRateType, CustomerResponse, CustomerType, PAYMENT_MODE_LABELS,
  UpdateCustomerRequest
} from '@core/models/customer.model';
import { formProblems } from '@shared/utils/error-reason.util';
import { NotificationService } from '@core/services/notification.service';

const PINCODE = /^[0-9]{6}$/;
const CODE = /^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE = /^[+]?[0-9 \-]{7,20}$/;
const GSTIN = /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/;
const PAN = /^[A-Z]{5}[0-9]{4}[A-Z]$/;

const TYPE_OPTS: SelectOption[] = CUSTOMER_TYPES.map((t) => ({
  value: t, label: t.charAt(0) + t.slice(1).toLowerCase()
}));

const PAYMENT_OPTS: SelectOption[] = CUSTOMER_PAYMENT_MODES.map((m) => ({ value: m, label: PAYMENT_MODE_LABELS[m] }));
const FREQUENCY_OPTS: SelectOption[] = BILLING_FREQUENCIES.map((m) => ({ value: m, label: BILLING_FREQUENCY_LABELS[m] }));
const RATE_TYPE_OPTS: SelectOption[] = [{ value: 'PER_KG', label: 'Per KG' }, { value: 'PER_BOX', label: 'Per Box' }];

/** Checked on the trimmed value, same reasoning as BranchForm's `emailish`. */
function emailish(control: AbstractControl): ValidationErrors | null {
  const value = (control.value ?? '').trim();
  return !value || EMAIL.test(value) ? null : { email: true };
}

function upperPattern(pattern: RegExp) {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = (control.value ?? '').trim().toUpperCase();
    return !value || pattern.test(value) ? null : { pattern: true };
  };
}

/**
 * Reactive create/edit editor for a customer. Validators mirror CreateCustomerRequest /
 * UpdateCustomerRequest. `customerCode`: blank on create generates one server-side; on edit
 * it can be changed (must stay unique in the company), blank keeps the current code. GST is required only when `customerType`
 * is BUSINESS — enforced here too so the error surfaces before the API round-trip, mirroring
 * the server's `Customer.applyInvariants()` rule.
 */
@Component({
  selector: 'app-customer-form',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, UiCard, UiInput, UiSelect, UiButton, UiAutocomplete, MatCheckboxModule, CatchAllRateCards],
  template: `
    <form [formGroup]="form" (ngSubmit)="submit()" class="cform">
      <app-card title="Basic Information" subtitle="Identity and classification.">
        <div class="grid">
          <app-input [control]="c('customerCode')" label="Customer Code"
                     [placeholder]="isCreate() ? 'Blank gives next, e.g. AMBX001' : 'Blank keeps the current code'" [maxLength]="50" />
          <app-select [control]="c('customerType')" label="Customer Type" [options]="types" placeholder="Select a type" />
          @if (isBusiness()) {
            <app-input [control]="c('companyName')" label="Company Name" placeholder="Acme Traders" [maxLength]="150" />
            @if (!hasChildren()) {
              <!-- A head office over this depot: reports can then show the whole group. Clear to unlink. -->
              <app-autocomplete [control]="c('parentCustomerId')" label="Parent Customer" [options]="parentChoices()"
                placeholder="None — type to search" [wrap]="true" />
            }
          }
        </div>
      </app-card>

      <app-card title="Contact Person" subtitle="Who to reach for this customer.">
        <div class="grid">
          <app-input [control]="c('firstName')" label="First Name" [required]="true" placeholder="Asha" [maxLength]="100" />
          <app-input [control]="c('middleName')" label="Middle Name" placeholder="" [maxLength]="100" />
          <app-input [control]="c('lastName')" label="Last Name" [required]="true" placeholder="Shah" [maxLength]="100" />
        </div>
      </app-card>

      <app-card title="Contact" subtitle="How to reach this customer.">
        <div class="grid">
          <app-input [control]="c('mobile')" type="tel" [mobile]="true" label="Mobile" [required]="true" placeholder="10-digit mobile" />
          <app-input [control]="c('alternateMobile')" type="tel" [mobile]="true" label="Alternate Mobile" placeholder="10-digit mobile" />
          <app-input [control]="c('email')" label="Email" type="email" placeholder="asha@company.com" [maxLength]="255" />
        </div>
      </app-card>

      <app-card title="Tax Details" [subtitle]="isBusiness() ? 'GST is mandatory for a TBB customer.' : 'Optional for an individual customer.'">
        <div class="grid">
          <app-input [control]="c('gstNumber')" label="GST Number" [required]="isBusiness()" placeholder="27ABCDE1234F1Z5" [maxLength]="15" />
          <app-input [control]="c('panNumber')" label="PAN Number" placeholder="ABCDE1234F" [maxLength]="10" />
        </div>
      </app-card>

      <app-card title="Payment &amp; Billing" subtitle="Default payment mode (a booking can still override it) and how often this customer is invoiced.">
        <div class="grid">
          <app-input [control]="c('contactPerson')" label="Contact Person" placeholder="Asha Shah" [maxLength]="150" />
          <!-- TBB bookings: volumetric weight = L × B × H (cm) ÷ 27000 × CFT × boxes; blank = 6. -->
          <app-input [control]="c('cft')" label="CFT (L × B × H ÷ 27000 × CFT)" type="number" [step]="0.01" [min]="0"
            placeholder="Blank = 6" />
          @if (isBusiness()) {
            <!-- Replaces the company's default minimum chargeable weight on this customer's bookings. -->
            <app-input [control]="c('minChargeableWeightKg')" label="Minimum chargeable weight (kg)" type="number"
              [step]="0.001" [min]="0" [placeholder]="minWeightHint()" errorMessage="Enter 0 or more, up to 3 decimals" />
            <!-- Per Box: freight = boxes x the destination district's rate (Customer Box Rates page). -->
            <app-select [control]="c('rateType')" label="Rate type" [options]="rateTypes" />
          }
          <app-select [control]="c('defaultPaymentMode')" label="Payment Mode" [options]="paymentModes" />
          <app-select [control]="c('billingFrequency')" label="Billing Frequency" [options]="frequencies" />
        </div>
      </app-card>

      <app-card title="Billing Address" subtitle="Where invoices are addressed. Pickup and delivery addresses are added after the customer is created.">
        <div class="grid">
          <app-input [control]="c('billingAddressLine1')" label="Address Line 1" [maxLength]="255" />
          <app-input [control]="c('billingAddressLine2')" label="Address Line 2" [maxLength]="255" />
          <app-input [control]="c('billingCity')" label="City" [maxLength]="100" />
          <app-input [control]="c('billingState')" label="State" [maxLength]="100" />
          <app-input [control]="c('billingPincode')" label="Pincode" [maxLength]="6" placeholder="411001" />
        </div>
      </app-card>

      @if (isCreate() && isBusiness()) {
        <app-catch-all-rate-cards />
      }

      <app-card title="Communication Preferences" subtitle="Which channels this customer may be notified on — off by request, on by default.">
        <div class="cform__prefs">
          <mat-checkbox [formControl]="c('whatsappEnabled')">WhatsApp</mat-checkbox>
          <mat-checkbox [formControl]="c('smsEnabled')">SMS</mat-checkbox>
          <mat-checkbox [formControl]="c('emailEnabled')">Email</mat-checkbox>
        </div>
      </app-card>

      <div class="cform__bar">
        <span class="cform__note">@if (form.invalid && form.touched) { Fix the highlighted fields before saving. }</span>
        <div class="cform__actions">
          <app-button variant="stroked" (pressed)="cancelled.emit()">Cancel</app-button>
          <app-button type="submit" icon="save" [loading]="saving()" [disabled]="!isCreate() && form.pristine">
            {{ isCreate() ? 'Create Customer' : 'Save Changes' }}
          </app-button>
        </div>
      </div>
    </form>
  `,
  styles: [`
    /* padding-bottom clears the sticky action bar below: with enough cards, the form's
       total height can end up short enough that .cform__bar's sticky bottom:0 position
       visually overlaps the last card's own tail content instead of sitting below it
       (found live: the Communication Preferences checkboxes were painted, but hidden
       under the sticky bar's opaque background). */
    .cform { display:flex; flex-direction:column; gap:16px; padding-bottom:88px; }
    .grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px 20px; }
    .cform__prefs { display:flex; gap:24px; flex-wrap:wrap; }
    .stat { display:flex; flex-direction:column; gap:6px; justify-content:center; }
    .stat__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .stat__v { font:600 17px var(--font-sans); color:var(--content-fg); }
    .stat__h { font:400 15px var(--font-sans); color:var(--content-muted); }
    .mono { font-family:var(--font-mono, ui-monospace); }
    .cform__bar { position:sticky; bottom:0; display:flex; align-items:center; justify-content:space-between;
      gap:16px; padding:14px 16px; background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .cform__note { font:500 16px var(--font-sans); color:var(--danger); }
    .cform__actions { display:flex; gap:10px; }
    @media (max-width:760px){ .grid { grid-template-columns:1fr; } }
  `]
})
export class CustomerForm {
  private readonly notify = inject(NotificationService);
  private readonly fb = inject(FormBuilder);
  private readonly perms = inject(PermissionService);

  readonly mode = input<'create' | 'edit'>('create');
  readonly customer = input<CustomerResponse | null>(null);
  readonly saving = input(false);
  /** Pre-selected type when creating (the TBB Customer menu starts at BUSINESS). */
  readonly initialType = input<CustomerType>('INDIVIDUAL');
  /** Business customers that may be picked as this one's parent (the page loads them). */
  readonly parentOptions = input<SelectOption[]>([]);
  /** Company Settings → Shipment → default chargeable weight, shown in the hint of the
   *  customer's own minimum (null until the host page loads it). */
  readonly companyMinWeightKg = input<number | null>(null);
  protected readonly minWeightHint = computed(() => {
    const kg = this.companyMinWeightKg();
    return kg == null ? 'Empty = company default' : `Empty = company default (${kg} kg)`;
  });

  readonly saved = output<CreateCustomerRequest | UpdateCustomerRequest>();
  readonly cancelled = output<void>();

  private readonly catchAll = viewChild(CatchAllRateCards);

  /** Catch-all rates typed on a business-customer create form (empty otherwise). */
  catchAllRates() { return this.catchAll()?.values() ?? {}; }

  protected readonly types = TYPE_OPTS;
  protected readonly paymentModes = PAYMENT_OPTS;
  protected readonly frequencies = FREQUENCY_OPTS;
  protected readonly rateTypes = RATE_TYPE_OPTS;
  protected readonly isCreate = computed(() => this.mode() === 'create');
  private readonly hydrated = signal(false);

  protected readonly form: FormGroup = this.build();
  private readonly typeValue = signal<CustomerType>('INDIVIDUAL');
  protected readonly isBusiness = computed(() => this.typeValue() === 'BUSINESS');
  /** A customer with children cannot itself have a parent (one level only). */
  protected readonly hasChildren = computed(() => (this.customer()?.childCount ?? 0) > 0);
  /** Every business customer except this one and customers that are themselves children. */
  protected readonly parentChoices = computed(() =>
    this.parentOptions().filter((o) => o.value !== this.customer()?.id));

  constructor() {
    effect(() => { const c = this.customer(); if (c && this.mode() === 'edit') this.hydrate(c); });
    // The rate type is a rate setting: others see it but cannot change it (the server refuses too).
    effect(() => {
      const permission = this.mode() === 'create' ? 'CUSTOMER_RATE_CREATE' : 'CUSTOMER_RATE_UPDATE';
      const may = this.perms.hasRole(AppRole.COMPANY_ADMIN) || this.perms.hasPermission(permission);
      const control = this.form.get('rateType')!;
      if (may) control.enable(); else control.disable();
    });
    this.form.get('customerType')!.valueChanges.subscribe((v) => this.typeValue.set(v));
    effect(() => {
      const t = this.initialType();
      if (this.mode() === 'create' && this.form.get('customerType')!.pristine) {
        this.form.get('customerType')!.setValue(t);
      }
    });
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  private hydrate(cust: CustomerResponse): void {
    if (this.hydrated()) return;
    this.form.patchValue({
      customerCode: cust.customerCode ?? '',
      customerType: cust.customerType, companyName: cust.companyName ?? '',
      firstName: cust.firstName, middleName: cust.middleName ?? '', lastName: cust.lastName,
      mobile: cust.mobile, alternateMobile: cust.alternateMobile ?? '', email: cust.email ?? '',
      gstNumber: cust.gstNumber ?? '', panNumber: cust.panNumber ?? '',
      whatsappEnabled: cust.whatsappEnabled, smsEnabled: cust.smsEnabled, emailEnabled: cust.emailEnabled,
      contactPerson: cust.contactPerson ?? '',
      defaultPaymentMode: cust.defaultPaymentMode ?? 'PAID', billingFrequency: cust.billingFrequency ?? 'MONTHLY',
      cft: cust.cft ?? null, minChargeableWeightKg: cust.minChargeableWeightKg ?? null, rateType: cust.rateType ?? 'PER_KG', parentCustomerId: cust.parentCustomerId ?? null,
      billingAddressLine1: cust.billingAddressLine1 ?? '', billingAddressLine2: cust.billingAddressLine2 ?? '',
      billingCity: cust.billingCity ?? '', billingState: cust.billingState ?? '', billingPincode: cust.billingPincode ?? ''
    }, { emitEvent: true });
    this.typeValue.set(cust.customerType);
    this.form.markAsPristine();
    this.hydrated.set(true);
  }

  private build(): FormGroup {
    return this.fb.group({
      customerCode: ['', [Validators.pattern(CODE), Validators.maxLength(50)]],
      customerType: ['INDIVIDUAL' as CustomerType, Validators.required],
      companyName: ['', Validators.maxLength(150)],
      firstName: ['', [Validators.required, Validators.maxLength(100)]],
      middleName: ['', Validators.maxLength(100)],
      lastName: ['', [Validators.required, Validators.maxLength(100)]],
      mobile: ['', [Validators.required, Validators.pattern(PHONE), Validators.maxLength(20)]],
      alternateMobile: ['', [Validators.pattern(PHONE), Validators.maxLength(20)]],
      email: ['', [emailish, Validators.maxLength(255)]],
      gstNumber: ['', [upperPattern(GSTIN), Validators.maxLength(15)]],
      panNumber: ['', [upperPattern(PAN), Validators.maxLength(10)]],
      whatsappEnabled: [true],
      smsEnabled: [true],
      emailEnabled: [true],
      contactPerson: ['', Validators.maxLength(150)],
      defaultPaymentMode: ['PAID' as CustomerPaymentMode, Validators.required],
      billingFrequency: ['MONTHLY' as BillingFrequency, Validators.required],
      cft: [null as number | null, [Validators.min(0.01), Validators.max(100)]],
      minChargeableWeightKg: [null as number | null, [Validators.min(0), Validators.max(9999999.999)]],
      rateType: ['PER_KG' as CustomerRateType],
      parentCustomerId: [null as string | null],
      billingAddressLine1: ['', Validators.maxLength(255)],
      billingAddressLine2: ['', Validators.maxLength(255)],
      billingCity: ['', Validators.maxLength(100)],
      billingState: ['Maharashtra', Validators.maxLength(100)],
      billingPincode: ['', Validators.pattern(PINCODE)]
    });
  }

  protected submit(): void {
    if (this.isBusiness() && !this.c('gstNumber').value?.trim()) {
      this.c('gstNumber').setErrors({ required: true });
    }
    if (this.form.invalid || (this.catchAll() && !this.catchAll()!.validate())) { this.form.markAllAsTouched(); this.notify.error(this.form.invalid ? formProblems(this.form) : 'Check the rate numbers.'); return; }

    const v = this.form.getRawValue();
    const trim = (s: string | null) => (s && s.trim() ? s.trim() : null);
    const upper = (s: string | null) => (s && s.trim() ? s.trim().toUpperCase() : null);

    const common = {
      customerType: v.customerType as CustomerType,
      companyName: trim(v.companyName),
      firstName: v.firstName.trim(), middleName: trim(v.middleName), lastName: v.lastName.trim(),
      mobile: v.mobile.trim(), alternateMobile: trim(v.alternateMobile), email: trim(v.email),
      gstNumber: upper(v.gstNumber), panNumber: upper(v.panNumber),
      whatsappEnabled: !!v.whatsappEnabled, smsEnabled: !!v.smsEnabled, emailEnabled: !!v.emailEnabled,
      contactPerson: trim(v.contactPerson),
      defaultPaymentMode: v.defaultPaymentMode as CustomerPaymentMode,
      billingFrequency: v.billingFrequency as BillingFrequency,
      cft: v.cft === null || v.cft === '' || Number.isNaN(Number(v.cft)) ? null : Number(v.cft),
      minChargeableWeightKg: v.customerType !== 'BUSINESS' || v.minChargeableWeightKg === null
        || v.minChargeableWeightKg === '' || Number.isNaN(Number(v.minChargeableWeightKg))
        ? null : Math.round(Number(v.minChargeableWeightKg) * 1000) / 1000,
      rateType: (v.customerType === 'BUSINESS' ? v.rateType : 'PER_KG') as CustomerRateType,
      parentCustomerId: v.customerType === 'BUSINESS' && v.parentCustomerId ? (v.parentCustomerId as string) : null,
      billingAddressLine1: trim(v.billingAddressLine1), billingAddressLine2: trim(v.billingAddressLine2),
      billingCity: trim(v.billingCity), billingState: trim(v.billingState), billingPincode: trim(v.billingPincode)
    };

    if (this.isCreate()) {
      this.saved.emit({ customerCode: trim(v.customerCode), ...common });
    } else {
      this.saved.emit({ ...common, version: this.customer()!.version, customerCode: upper(v.customerCode) });
    }
  }
}
