import { catchError, distinctUntilChanged, EMPTY, map, merge, of, switchMap } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  afterNextRender, ChangeDetectionStrategy, Component, computed, effect, ElementRef, inject, Injector, input, output,
  signal, untracked, OnInit
} from '@angular/core';
import {
  AbstractControl, FormBuilder, FormControl, FormGroup, ReactiveFormsModule, ValidationErrors,
  Validators
} from '@angular/forms';
import { MatIconModule } from '@angular/material/icon';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiButton } from '@shared/components/ui-button/ui-button';
import {
  BranchRateLevel, BranchRateType, BranchResponse, BranchType, BRANCH_TYPES,
  BranchUserRequest, CreateBranchRequest, UpdateBranchRequest
} from '@core/models/branch.model';
import { BranchService, GeographyOption, Lookup } from '../branch.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { formProblems } from '@shared/utils/error-reason.util';
import { NotificationService } from '@core/services/notification.service';

const DEFAULT_COUNTRY = 'india';
const DEFAULT_STATE = 'maharashtra';

function toOptions(rows: GeographyOption[]): SelectOption[] {
  return rows.map((r) => ({ value: r.id, label: r.name }));
}

const CODE = /^[A-Za-z0-9][A-Za-z0-9_ -]{1,48}[A-Za-z0-9]$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const PHONE = /^[+]?[0-9 \-]{7,20}$/;
const GSTIN = /^[0-9]{2}[A-Za-z]{5}[0-9]{4}[A-Za-z][1-9A-Za-z]Z[0-9A-Za-z]$/;
const PAN = /^[A-Za-z]{5}[0-9]{4}[A-Za-z]$/;
const DAYS = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];

const TYPE_LABELS: Record<BranchType, string> = {
  CP: 'CP (Channel Partner)', BRANCH: 'Branch', HUB: 'Hub', PICKUP_DELIVERY_PARTNER: 'Vendor'
};
const TYPE_OPTS: SelectOption[] = BRANCH_TYPES.map((t) => ({ value: t, label: TYPE_LABELS[t] }));
const DAY_OPTS: SelectOption[] = DAYS.map((d) => ({ value: d, label: d }));
const RATE_LEVEL_OPTS: SelectOption[] = [
  { value: 'SELF', label: 'Self (own rates)' },
  { value: 'DISTRICT', label: 'District (home district rates)' }
];
const RATE_TYPE_OPTS: SelectOption[] = [
  { value: 'PER_KG', label: 'Per Kg' },
  { value: 'PER_BOX', label: 'Per Box' }
];
const PINCODE = /^[0-9]{6}$/;

/** The switches of the Operations section, in the order they always had. */
const FLAGS = [
  { name: 'allowBooking', label: 'Booking', hint: 'Accept new shipment bookings' },
  { name: 'allowDelivery', label: 'Delivery', hint: 'Deliver shipments to consignees' },
  { name: 'allowPickup', label: 'Pickup', hint: 'Field pickups from senders' },
  { name: 'allowManifest', label: 'Manifest', hint: 'Build outbound manifests' },
  { name: 'allowCashCollection', label: 'Cash Collection', hint: 'Collect COD at counter' },
  { name: 'allowWallet', label: 'Wallet', hint: 'Prepaid wallet billing' },
  { name: 'instantCommission', label: 'Instant Commission', hint: 'Credit branch commission the moment a PREPAID booking debits' }
] as const;

/** The collapsed sections below the Essentials card, with the controls each one holds. */
type SectionId = 'login' | 'contact' | 'address' | 'hours' | 'operations' | 'tax' | 'charges' | 'notes';
const SECTION_FIELDS: Record<SectionId, string[]> = {
  login: ['branchUser'],
  contact: ['email', 'alternateMobile'],
  address: ['addressLine1', 'addressLine2', 'country', 'countryId', 'taluka', 'postalCode', 'latitude', 'longitude'],
  hours: ['openingTime', 'closingTime', 'workingDays'],
  operations: FLAGS.map((f) => f.name),
  tax: ['gstNumber', 'panNumber'],
  charges: ['gstPercentage', 'commissionOnOtherCharges', 'commissionOnBasicFreight', 'companyServiceChargePercentage',
    'drsChargePerQty', 'deliveryCommissionRatePerKg', 'deliveryCommissionMinWeightKg', 'odaChargeAmount'],
  notes: ['remarks']
};
const SECTION_ORDER = Object.keys(SECTION_FIELDS) as SectionId[];

/** A form value as display text: blank for nothing, else trimmed. */
const txt = (v: unknown): string => (v === null || v === undefined ? '' : String(v).trim());
/** A number field in a summary — a dash when it was cleared. */
const num = (v: unknown): string => txt(v) || '—';

/** Master labels arrive as "India (IN)" — the name with its code appended. */
const plainName = (label: string) => label.replace(/\s*\([^)]*\)\s*$/, '').trim().toLowerCase();

/**
 * Email, checked on the trimmed value — the submit trims and so does the server, so
 * rejecting a pasted " a@b.test " would be an error about nothing.
 */
function emailish(control: AbstractControl): ValidationErrors | null {
  const value = (control.value ?? '').trim();
  return !value || EMAIL.test(value) ? null : { email: true };
}

/**
 * Reactive create/edit editor for a branch. Validators mirror CreateBranchRequest /
 * UpdateBranchRequest so a bad body is rejected before the API. `branchCode` is editable in
 * both modes. The manager is set on create but changed through
 * the assign-manager endpoint afterwards, so in edit it is read-only with a pointer to the
 * dialog; `status` likewise has its own lifecycle endpoints. Edit emits UpdateBranchRequest
 * carrying the last-read `version`.
 *
 * On create the form also carries the branch's **login account** (the `branchUser` block):
 * one submit creates the branch, its user and its wallet. Every field there is optional —
 * left empty, the backend derives `<branch-code>@<company>.local` and generates a password
 * it returns once. In edit the section is absent: the account exists and is managed from
 * Users.
 *
 * Layout — short form first: the Essentials card (code, name, type, mobile, state, district,
 * city) is always open; everything else sits in collapsed sections that summarise their
 * current values, so the defaults can be checked without opening them. A submit with an
 * invalid field in a closed section opens that section and scrolls to the first error.
 * Create and edit share the layout; only the Login section is create-only.
 *
 * Honesty: the UI-10 spec's Owner/Contact-Person field has no column on the backend branch;
 * it is omitted rather than faked. "Vendor Type" maps to `branchType`, "Area" to `district`,
 * "Pincode" to `postalCode`. GST/PAN are branch-level fields (a company may run branches
 * under different state GSTINs), editable in both create and edit.
 */
@Component({
  selector: 'app-branch-form',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MatIconModule, MatSlideToggleModule, UiCard, UiInput, UiSelect, UiButton],
  template: `
    <form [formGroup]="form" (ngSubmit)="submit()" class="bform">
      <app-card class="essentials" title="Essentials"
                subtitle="What a new branch needs. Everything else is optional — open a section below to fill it in.">
        <div class="grid">
          <app-input [control]="c('branchCode')" label="Branch Code" [required]="true" placeholder="PUNE_MAIN" [maxLength]="50" />
          <app-input [control]="c('branchName')" label="Branch Name" [required]="true" placeholder="Pune Main Branch" [maxLength]="150" />
          <app-select [control]="c('branchType')" label="Vendor / Branch Type" [options]="types" placeholder="Select a type" />
          <app-input [control]="c('mobile')" type="tel" [mobile]="true" label="Mobile" placeholder="10-digit mobile" />
          @if (isCreate()) {
            <app-select [control]="c('stateId')" label="State" [options]="stateOpts()"
                        [allowEmpty]="true" emptyLabel="Not set" placeholder="Select a country first" />
            <app-select [control]="c('districtId')" label="Area / District" [options]="districtOpts()"
                        [allowEmpty]="true" emptyLabel="Not set" placeholder="Select a state first" />
            <app-select [control]="c('cityId')" label="City" [options]="cityOpts()"
                        [allowEmpty]="true" emptyLabel="Not set" placeholder="Select a district first" />
          } @else {
            <app-input [control]="c('state')" label="State" placeholder="Maharashtra" [maxLength]="100" />
            <app-input [control]="c('district')" label="Area / District" placeholder="Shivajinagar" [maxLength]="100" />
            <app-input [control]="c('city')" label="City" placeholder="Pune" [maxLength]="100" />
            <div class="stat"><span class="stat__l">Manager</span>
              <span class="stat__v">{{ managerName() }}</span><span class="stat__h">Change via “Assign Manager”</span></div>
          }
        </div>
      </app-card>

      @if (isCp()) {
        <app-card class="rate" title="Rates"
                  subtitle="Per Box prices walk-in bookings from CP Box Rates. Per Kg uses District level prices: this CP's own rates first, then its home district's rates.">
          <div class="grid">
            <app-select [control]="c('rateType')" label="Rate type" [options]="rateTypes" />
            <app-select [control]="c('rateLevel')" label="Rate level" [options]="rateLevels" />
            @if (isAdmin) {
              <app-select [control]="c('homeStateId')" label="Home state" [options]="homeStateOpts()"
                          placeholder="Select a state to list its districts" />
            }
            <app-select [control]="c('homeDistrictId')" label="Home district" [options]="homeDistrictOpts()"
                        [placeholder]="isAdmin ? 'Select a state first' : 'Not set'" />
          </div>
          @if (needsHomeDistrict()) { <p class="bform__err">Choose the home district first.</p> }
        </app-card>
      }

      <app-card title="More details" subtitle="Defaults are already filled in. Click a section to see or change it.">
        <div class="secs">
          @if (isCreate()) {
            <div class="sec" data-section="login" [class.sec--open]="isOpen('login')" [class.sec--err]="hasError('login')">
              <button type="button" class="sec__head" aria-controls="sec-login" [attr.aria-expanded]="isOpen('login')" (click)="toggle('login')">
                <mat-icon class="sec__chev">{{ isOpen('login') ? 'expand_more' : 'chevron_right' }}</mat-icon>
                <span class="sec__t">Login</span><span class="sec__sum">{{ summary().login }}</span>
              </button>
              <div class="sec__body" id="sec-login" [hidden]="!isOpen('login')">
                <p class="bform__hint bform__hint--top">
                  The login for this branch, created with it and its wallet. Login email and mobile are the
                  branch's Mobile above and Email under More contact.
                </p>
                <div class="grid">
                  <app-input [control]="u('firstName')" label="First Name" [maxLength]="100"
                             placeholder="Defaults to the branch name" />
                  <app-input [control]="u('lastName')" label="Last Name" placeholder="Branch" [maxLength]="100" />
                  <app-input [control]="u('password')" label="Password" type="password" [maxLength]="128"
                             [togglePassword]="true" autocomplete="new-password"
                             placeholder="Leave blank to generate one" />
                </div>
                <p class="bform__hint">
                  The account is created active with the <strong>Branch Manager</strong> role and is
                  made this branch's manager. Leave the password blank
                  and the generated one is shown <strong>once</strong>, right after saving — it
                  cannot be read back, only reset.
                </p>
              </div>
            </div>
          }

          <div class="sec" data-section="contact" [class.sec--open]="isOpen('contact')" [class.sec--err]="hasError('contact')">
            <button type="button" class="sec__head" aria-controls="sec-contact" [attr.aria-expanded]="isOpen('contact')" (click)="toggle('contact')">
              <mat-icon class="sec__chev">{{ isOpen('contact') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">More contact</span><span class="sec__sum">{{ summary().contact }}</span>
            </button>
            <div class="sec__body" id="sec-contact" [hidden]="!isOpen('contact')">
              <div class="grid">
                <app-input [control]="c('email')" label="Email" type="email" placeholder="pune@company.com" [maxLength]="255" />
                <app-input [control]="c('alternateMobile')" type="tel" [mobile]="true" label="Alternate Mobile" placeholder="10-digit mobile" />
              </div>
            </div>
          </div>

          <div class="sec" data-section="address" [class.sec--open]="isOpen('address')" [class.sec--err]="hasError('address')">
            <button type="button" class="sec__head" aria-controls="sec-address" [attr.aria-expanded]="isOpen('address')" (click)="toggle('address')">
              <mat-icon class="sec__chev">{{ isOpen('address') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Full address</span><span class="sec__sum">{{ summary().address }}</span>
            </button>
            <div class="sec__body" id="sec-address" [hidden]="!isOpen('address')">
              <div class="grid">
                <app-input [control]="c('addressLine1')" label="Address Line 1" placeholder="Building, street" [maxLength]="255" />
                <app-input [control]="c('addressLine2')" label="Address Line 2" placeholder="Landmark, area" [maxLength]="255" />
                @if (isCreate()) {
                  <app-select [control]="c('countryId')" label="Country" [options]="countryOpts()"
                              [allowEmpty]="true" emptyLabel="Not set" placeholder="Select a country" />
                } @else {
                  <app-input [control]="c('country')" label="Country" placeholder="India" [maxLength]="100" />
                }
                <app-input [control]="c('taluka')" label="Taluka" placeholder="Haveli" [maxLength]="100" />
                <app-input [control]="c('postalCode')" label="Pincode" placeholder="411005" [maxLength]="20" />
                <app-input [control]="c('latitude')" label="Latitude" type="number" [step]="0.000001" [min]="-90" [max]="90" placeholder="18.520430" />
                <app-input [control]="c('longitude')" label="Longitude" type="number" [step]="0.000001" [min]="-180" [max]="180" placeholder="73.856743" />
              </div>
              <p class="bform__hint">
                Leave latitude and longitude blank to auto-detect them from the address. Set both manually to
                override or when auto-detection can't resolve this location.
              </p>
            </div>
          </div>

          <div class="sec" data-section="hours" [class.sec--open]="isOpen('hours')" [class.sec--err]="hasError('hours')">
            <button type="button" class="sec__head" aria-controls="sec-hours" [attr.aria-expanded]="isOpen('hours')" (click)="toggle('hours')">
              <mat-icon class="sec__chev">{{ isOpen('hours') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Working hours</span><span class="sec__sum">{{ summary().hours }}</span>
            </button>
            <div class="sec__body" id="sec-hours" [hidden]="!isOpen('hours')">
              <div class="grid">
                <label class="dt"><span class="dt__l">Opening Time</span>
                  <input class="dt__i" type="time" [formControl]="c('openingTime')" /></label>
                <label class="dt"><span class="dt__l">Closing Time</span>
                  <input class="dt__i" type="time" [formControl]="c('closingTime')" /></label>
                <app-select [control]="c('workingDays')" label="Working Days" [options]="dayOpts" [multiple]="true" placeholder="Any" />
              </div>
              <p class="bform__hint">Optional — closing must be after opening.</p>
            </div>
          </div>

          <div class="sec" data-section="operations" [class.sec--open]="isOpen('operations')" [class.sec--err]="hasError('operations')">
            <button type="button" class="sec__head" aria-controls="sec-operations" [attr.aria-expanded]="isOpen('operations')" (click)="toggle('operations')">
              <mat-icon class="sec__chev">{{ isOpen('operations') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Operations</span><span class="sec__sum">{{ summary().operations }}</span>
            </button>
            <div class="sec__body" id="sec-operations" [hidden]="!isOpen('operations')">
              <div class="flags">
                @for (f of flags; track f.name) {
                  <label class="flag"><mat-slide-toggle [aria-label]="f.label" [formControl]="c(f.name)" />
                    <span><strong>{{ f.label }}</strong><em>{{ f.hint }}</em></span></label>
                }
              </div>
            </div>
          </div>

          <div class="sec" data-section="tax" [class.sec--open]="isOpen('tax')" [class.sec--err]="hasError('tax')">
            <button type="button" class="sec__head" aria-controls="sec-tax" [attr.aria-expanded]="isOpen('tax')" (click)="toggle('tax')">
              <mat-icon class="sec__chev">{{ isOpen('tax') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Tax details</span><span class="sec__sum">{{ summary().tax }}</span>
            </button>
            <div class="sec__body" id="sec-tax" [hidden]="!isOpen('tax')">
              <div class="grid">
                <app-input [control]="c('gstNumber')" label="GST Number" placeholder="27AAAAA0000A1Z5" [maxLength]="15" />
                <app-input [control]="c('panNumber')" label="PAN Number" placeholder="AAAAA0000A" [maxLength]="10" />
              </div>
            </div>
          </div>

          <div class="sec" data-section="charges" [class.sec--open]="isOpen('charges')" [class.sec--err]="hasError('charges')">
            <button type="button" class="sec__head" aria-controls="sec-charges" [attr.aria-expanded]="isOpen('charges')" (click)="toggle('charges')">
              <mat-icon class="sec__chev">{{ isOpen('charges') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Charges</span><span class="sec__sum">{{ summary().charges }}</span>
            </button>
            <div class="sec__body" id="sec-charges" [hidden]="!isOpen('charges')">
              <div class="grid">
                <app-input [control]="c('gstPercentage')" label="GST %" type="number" [min]="0" [max]="100" [step]="0.01" placeholder="18" />
                <app-input [control]="c('commissionOnOtherCharges')" label="Company Commission on Other Charges %" type="number" [min]="0" [max]="100" [step]="0.01" placeholder="20" />
                <app-input [control]="c('commissionOnBasicFreight')" label="Commission on Basic Freight %" type="number" [min]="0" [max]="100" [step]="0.01" placeholder="10" />
                <app-input [control]="c('companyServiceChargePercentage')" label="Company Service Charge %" type="number" [min]="0" [max]="100" [step]="0.01" placeholder="10" />
                <app-input [control]="c('drsChargePerQty')" label="DRS Charge per Qty" type="number" [min]="0" [step]="0.01" placeholder="2" />
                <app-input [control]="c('deliveryCommissionRatePerKg')" label="Delivery Commission per Kg" type="number" [min]="0" [step]="0.01" placeholder="1.5" />
                <app-input [control]="c('deliveryCommissionMinWeightKg')" label="Delivery Commission Minimum Weight (Kg)" type="number" [min]="0" [step]="0.01" placeholder="10" />
                <app-input [control]="c('odaChargeAmount')" label="ODA Charge Amount" type="number" [min]="0" [step]="0.01" placeholder="0" />
              </div>
              <p class="bform__hint">Branch-level percentages applied to shipment charges.</p>
            </div>
          </div>

          <div class="sec" data-section="notes" [class.sec--open]="isOpen('notes')" [class.sec--err]="hasError('notes')">
            <button type="button" class="sec__head" aria-controls="sec-notes" [attr.aria-expanded]="isOpen('notes')" (click)="toggle('notes')">
              <mat-icon class="sec__chev">{{ isOpen('notes') ? 'expand_more' : 'chevron_right' }}</mat-icon>
              <span class="sec__t">Notes</span><span class="sec__sum">{{ summary().notes }}</span>
            </button>
            <div class="sec__body" id="sec-notes" [hidden]="!isOpen('notes')">
              <app-input [control]="c('remarks')" label="Remarks" placeholder="Any internal note about this branch" [maxLength]="500" />
            </div>
          </div>
        </div>
      </app-card>

      <div class="bform__bar">
        <span class="bform__note">@if (form.invalid && form.touched) { Fix the highlighted fields before saving. }</span>
        <div class="bform__actions">
          <app-button variant="stroked" (pressed)="cancelled.emit()">Cancel</app-button>
          <app-button type="submit" icon="save" [loading]="saving()" [disabled]="!isCreate() && form.pristine">
            {{ isCreate() ? 'Create Branch' : 'Save Changes' }}
          </app-button>
        </div>
      </div>
    </form>
  `,
  styles: [`
    .bform { display:flex; flex-direction:column; gap:16px; }
    .grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px 20px; }
    .stat { display:flex; flex-direction:column; gap:6px; justify-content:center; }
    .stat__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .stat__v { font:600 17px var(--font-sans); color:var(--content-fg); }
    .stat__h { font:400 15px var(--font-sans); color:var(--content-muted); }
    .mono { font-family:var(--font-mono, ui-monospace); }
    .dt { display:flex; flex-direction:column; gap:6px; }
    .dt__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .dt__i { height:42px; padding:0 12px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 17px var(--font-sans); color:var(--content-fg); }
    .dt__i:focus { outline:0; border-color:var(--brand-500); box-shadow:0 0 0 3px var(--brand-100); }
    .flags { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:14px 20px; }
    .flag { display:flex; align-items:center; gap:12px; cursor:pointer; }
    .flag span { display:flex; flex-direction:column; }
    .flag strong { font:600 17px var(--font-sans); color:var(--content-fg); }
    .flag em { font:400 15px var(--font-sans); color:var(--content-muted); font-style:normal; }
    .bform__bar { position:sticky; bottom:0; display:flex; align-items:center; justify-content:space-between;
      gap:16px; padding:14px 16px; background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .bform__note { font:500 16px var(--font-sans); color:var(--danger); }
    .bform__hint { margin:14px 0 0; font:400 15px var(--font-sans); color:var(--content-muted); line-height:1.55; }
    .bform__actions { display:flex; gap:10px; }
    .bform__err { margin:14px 0 0; font:500 16px var(--font-sans); color:var(--danger); }
    .bform__hint--top { margin:0 0 14px; }
    .secs { display:flex; flex-direction:column; margin:-8px 0; }
    .sec { border-bottom:1px solid var(--surface-border); }
    .sec:last-child { border-bottom:0; }
    .sec__head { display:flex; align-items:center; gap:10px; width:100%; padding:14px 4px; border:0; background:transparent;
      cursor:pointer; text-align:left; font:inherit; color:var(--content-fg); border-radius:var(--r-field); }
    .sec__head:hover { background:var(--brand-50); }
    .sec__head:focus-visible { outline:0; box-shadow:0 0 0 3px var(--brand-100); }
    .sec__chev { flex:0 0 auto; color:var(--brand-500); }
    .sec__t { flex:0 0 150px; font:600 17px var(--font-sans); color:var(--content-fg); }
    .sec__sum { flex:1; min-width:0; font:400 15px var(--font-sans); color:var(--content-muted);
      white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
    .sec--open .sec__sum { visibility:hidden; }
    .sec--err .sec__t, .sec--err .sec__chev { color:var(--danger); }
    .sec__body { padding:6px 4px 20px 38px; }
    .sec__body[hidden] { display:none; }
    @media (max-width:760px){
      .grid, .flags { grid-template-columns:1fr; }
      .sec__head { flex-wrap:wrap; }
      .sec__t { flex:1 1 auto; }
      .sec__sum { flex:1 0 100%; padding-left:34px; white-space:normal; }
      .sec--open .sec__sum { display:none; }
      .sec__body { padding-left:4px; }
    }
  `]
})
export class BranchForm implements OnInit {
  private readonly notify = inject(NotificationService);
  private readonly fb = inject(FormBuilder);
  private readonly service = inject(BranchService);
  private readonly masters = inject(MasterDataService);
  /** Only a company admin may change the rate level or home district. */
  protected readonly isAdmin = inject(PermissionService).hasRole(AppRole.COMPANY_ADMIN);

  readonly mode = input<'create' | 'edit'>('create');
  readonly branch = input<BranchResponse | null>(null);
  readonly managers = input<Lookup[]>([]);
  readonly saving = input(false);
  /** Create mode: preselects (and the caller may rely on) a branch type, e.g. Vendor. */
  readonly presetType = input<BranchType | null>(null);

  readonly saved = output<CreateBranchRequest | UpdateBranchRequest>();
  readonly cancelled = output<void>();

  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly injector = inject(Injector);

  protected readonly types = TYPE_OPTS;
  protected readonly flags = FLAGS;
  protected readonly dayOpts = DAY_OPTS;
  protected readonly isCreate = computed(() => this.mode() === 'create');
  private readonly hydrated = signal(false);

  protected readonly form: FormGroup = this.build();

  protected readonly managerOptions = computed<SelectOption[]>(() =>
    this.managers().map((m) => ({ value: m.id, label: m.hint ? `${m.label} · ${m.hint}` : m.label })));

  protected readonly managerName = computed(() => {
    const id = this.branch()?.managerId;
    if (!id) return 'Unassigned';
    return this.managers().find((m) => m.id === id)?.label ?? '—';
  });

  private readonly countries = signal<GeographyOption[]>([]);
  private readonly states = signal<GeographyOption[]>([]);
  private readonly districts = signal<GeographyOption[]>([]);
  private readonly cities = signal<GeographyOption[]>([]);

  protected readonly countryOpts = computed(() => toOptions(this.countries()));
  protected readonly stateOpts = computed(() => toOptions(this.states()));
  protected readonly districtOpts = computed(() => toOptions(this.districts()));
  protected readonly cityOpts = computed(() => toOptions(this.cities()));

  protected readonly rateLevels = RATE_LEVEL_OPTS;
  /** Per Box prices the CP's walk-in bookings from its CP Box Rates (see /cp-box-rates). */
  protected readonly rateTypes = RATE_TYPE_OPTS;
  protected readonly homeStateOpts = signal<SelectOption[]>([]);
  protected readonly homeDistrictOpts = signal<SelectOption[]>([]);
  /** Bumped on every form change (and hydrate, which emits nothing) for the readers below. */
  private readonly revision = signal(0);
  /** Set while the pincode pre-fill writes the state, so it does not reload or clear. */
  private prefilling = false;

  protected readonly isCp = computed(() => { this.revision(); return this.c('branchType').value === 'CP'; });
  protected readonly needsHomeDistrict = computed(() => {
    this.revision();
    return this.isAdmin && this.isCp() && this.lacksHomeDistrict();
  });

  /** Sections the user (or a failed submit) has opened; every one starts collapsed. */
  private readonly open = signal<ReadonlySet<SectionId>>(new Set());

  protected isOpen(id: SectionId): boolean { return this.open().has(id); }

  protected toggle(id: SectionId): void {
    this.open.update((s) => { const n = new Set(s); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  }

  private sectionInvalid(id: SectionId): boolean {
    return SECTION_FIELDS[id].some((n) => this.form.get(n)?.invalid);
  }

  /** Marks a section's title red once the form was touched, so a closed one with a problem shows it. */
  protected hasError(id: SectionId): boolean {
    this.revision();
    return this.form.touched && this.sectionInvalid(id);
  }

  /** One line per collapsed section, describing what it currently holds. */
  protected readonly summary = computed<Record<SectionId, string>>(() => {
    this.revision();
    const v = this.form.getRawValue();
    const user = v.branchUser ?? {};
    const off = FLAGS.filter((f) => !v[f.name]).map((f) => f.label);
    const days: string[] = v.workingDays ?? [];
    const open = txt(v.openingTime), close = txt(v.closingTime);
    const hours = open && close ? `${open}–${close}` : open ? `from ${open}` : close ? `until ${close}` : '';
    const lat = txt(v.latitude), lng = txt(v.longitude);
    const address = [txt(v.addressLine1), txt(v.addressLine2), txt(v.taluka),
      txt(v.postalCode) && `PIN ${txt(v.postalCode)}`, lat && lng ? 'location set' : '', txt(v.country)].filter(Boolean);
    const contact = [txt(v.email), txt(v.alternateMobile) && `alternate ${txt(v.alternateMobile)}`].filter(Boolean);
    const tax = [txt(v.gstNumber) && `GST ${txt(v.gstNumber).toUpperCase()}`,
      txt(v.panNumber) && `PAN ${txt(v.panNumber).toUpperCase()}`].filter(Boolean);
    return {
      login: `${txt(user.firstName) || txt(v.branchName) || 'Branch name'} · `
        + (txt(user.password) ? 'password set' : 'password auto-generated'),
      contact: contact.length ? contact.join(' · ') : 'No email or alternate mobile',
      address: address.length ? address.join(' · ') : 'Not entered',
      hours: hours || days.length ? [hours, days.length ? days.join(', ') : 'any day'].filter(Boolean).join(' · ') : 'Not set',
      operations: off.length ? `${off.join(', ')} off` : 'All on',
      tax: tax.length ? tax.join(' · ') : 'None',
      charges: `GST ${num(v.gstPercentage)}% · commission ${num(v.commissionOnOtherCharges)}% / `
        + `${num(v.commissionOnBasicFreight)}% · service ${num(v.companyServiceChargePercentage)}% · `
        + `DRS ₹${num(v.drsChargePerQty)} · ODA ₹${num(v.odaChargeAmount)}`,
      notes: txt(v.remarks) || 'None'
    };
  });

  /** Opens every section holding an invalid field, then brings the first error into view. */
  private revealErrors(): void {
    const bad = SECTION_ORDER.filter((id) => (id !== 'login' || this.isCreate()) && this.sectionInvalid(id));
    if (bad.length) this.open.update((s) => new Set([...s, ...bad]));
    this.revision.update((n) => n + 1);
    afterNextRender(() => {
      const root = this.host.nativeElement as HTMLElement;
      const first = root.querySelector<HTMLElement>('input.ng-invalid, mat-select.ng-invalid')
        ?? root.querySelector<HTMLElement>('.bform__err');
      first?.scrollIntoView?.({ behavior: 'smooth', block: 'center' });
      if (first instanceof HTMLInputElement) first.focus({ preventScroll: true });
    }, { injector: this.injector });
  }

  private lacksHomeDistrict(): boolean {
    return this.c('rateLevel').value === 'DISTRICT' && !this.c('homeDistrictId').value;
  }

  constructor() {
    this.wireRateFields();
    effect(() => { const b = this.branch(); if (b && this.mode() === 'edit') this.hydrate(b); });
    effect(() => { const t = this.presetType(); if (t && this.mode() === 'create') this.form.get('branchType')?.setValue(t); });
  }

  /** Not in the constructor: `mode` still reads 'create' there, so Edit would load the default
   *  country and state too, and their cascade empties the saved district and city. */
  ngOnInit(): void {
    if (this.isCreate()) {
      this.service.countries().subscribe((rows) => {
        this.countries.set(rows);
        // New branches default to India (the platform's home market).
        this.preselect('countryId', rows, DEFAULT_COUNTRY);
      });
      this.c('countryId').valueChanges.pipe(distinctUntilChanged()).subscribe((id) => {
        this.cascade('state', id);
        this.c('country').setValue(this.nameOf(this.countries(), id), { emitEvent: false });
      });
      this.c('stateId').valueChanges.pipe(distinctUntilChanged()).subscribe((id) => {
        this.cascade('district', id);
        this.c('state').setValue(this.nameOf(this.states(), id), { emitEvent: false });
      });
      this.c('districtId').valueChanges.pipe(distinctUntilChanged()).subscribe((id) => {
        this.cascade('city', id);
        this.c('district').setValue(this.nameOf(this.districts(), id), { emitEvent: false });
      });
      this.c('cityId').valueChanges.subscribe((id) => {
        this.c('city').setValue(this.nameOf(this.cities(), id), { emitEvent: false });
      });
    }
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  /** A control inside the create-only `branchUser` group. */
  protected u(name: string): FormControl { return this.form.get(['branchUser', name]) as FormControl; }

  private wireRateFields(): void {
    this.form.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.revision.update((n) => n + 1));
    // Only a CP can be priced per box, so any other type goes back to per kg.
    this.c('branchType').valueChanges.pipe(takeUntilDestroyed()).subscribe((type) => {
      if (type !== 'CP' && this.c('rateType').value !== 'PER_KG') this.c('rateType').setValue('PER_KG');
    });
    if (!this.isAdmin) {
      ['rateType', 'rateLevel', 'homeStateId', 'homeDistrictId'].forEach((n) => this.c(n).disable());
      return;
    }
    // Unscoped geography is capped at 100 rows, so districts are listed one state at a time.
    this.masters.masterOptionsScoped('states', {}).pipe(takeUntilDestroyed())
      .subscribe((o) => this.homeStateOpts.set(o));
    this.c('homeStateId').valueChanges.pipe(
      distinctUntilChanged(),
      switchMap((stateId: string | null) => {
        if (this.prefilling) return EMPTY;
        this.c('homeDistrictId').setValue(null);
        this.homeDistrictOpts.set([]);
        return stateId ? this.masters.masterOptionsScoped('districts', { stateId }) : EMPTY;
      }),
      takeUntilDestroyed()
    ).subscribe((o) => this.homeDistrictOpts.set(o));

    merge(this.c('postalCode').valueChanges, this.c('branchType').valueChanges, this.c('rateLevel').valueChanges).pipe(
      map(() => this.pincodeToPrefillFrom()),
      distinctUntilChanged(),
      switchMap((pincode) => pincode ? this.homeDistrictOf(pincode) : EMPTY),
      takeUntilDestroyed()
    ).subscribe((hit) => this.prefill(hit));
  }

  private pincodeToPrefillFrom(): string | null {
    const pincode = (this.c('postalCode').value ?? '').trim();
    return this.c('branchType').value === 'CP' && !this.c('homeDistrictId').value && PINCODE.test(pincode)
      ? pincode : null;
  }

  /** The postal directory names the district; match it to our masters for the ids.
   *  A convenience only, so any failure is silent. */
  private homeDistrictOf(pincode: string) {
    return this.masters.lookupPincodeArea(pincode).pipe(
      switchMap((area) => {
        if (!area.matched || !area.stateName || !area.districtName) return EMPTY;
        const stateName = area.stateName.trim().toLowerCase();
        const districtName = area.districtName.trim().toLowerCase();
        return this.masters.masterOptionsScoped('states', {}).pipe(
          switchMap((states) => {
            const stateId = states.find((s) => plainName(s.label) === stateName)?.value;
            if (!stateId) return EMPTY;
            return this.masters.masterOptionsScoped('districts', { stateId }).pipe(
              switchMap((districts) => {
                const districtId = districts.find((d) => plainName(d.label) === districtName)?.value;
                return districtId ? of({ stateId, districtId, districts }) : EMPTY;
              }));
          }));
      }),
      catchError(() => EMPTY));
  }

  private prefill(hit: { stateId: string; districtId: string; districts: SelectOption[] }): void {
    if (this.c('homeDistrictId').value) return;
    this.prefilling = true;
    this.c('homeStateId').setValue(hit.stateId);
    this.prefilling = false;
    this.homeDistrictOpts.set(hit.districts);
    this.c('homeDistrictId').setValue(hit.districtId);
    this.c('homeDistrictId').markAsDirty();
  }

  /** Shows the saved home district by name at once; an admin then gets its state's list. */
  private showSavedHomeDistrict(b: BranchResponse): void {
    const districtId = b.homeDistrictId;
    if (!districtId) return;
    this.homeDistrictOpts.set([{ value: districtId, label: b.homeDistrictName ?? '' }]);
    if (!this.isAdmin) return;
    this.masters.get(MASTER_DEFINITIONS.districts, districtId).pipe(
      switchMap((district) => {
        const stateId = district['stateId'] as string;
        this.prefilling = true;
        this.c('homeStateId').setValue(stateId);
        this.prefilling = false;
        return this.masters.masterOptionsScoped('districts', { stateId });
      }),
      catchError(() => EMPTY)
    ).subscribe((o) => this.homeDistrictOpts.set(o));
  }

  /** Clears and reloads everything beneath the level just changed. */
  private cascade(level: 'state' | 'district' | 'city', parentId: string | null): void {
    const resetLists: Record<string, () => void> = {
      state: () => { this.states.set([]); this.districts.set([]); this.cities.set([]); },
      district: () => { this.districts.set([]); this.cities.set([]); },
      city: () => this.cities.set([])
    };
    resetLists[level]();
    // A new parent invalidates every picked child id beneath it; leaving them would submit a
    // state/district/city that no longer belongs to the chosen country/state/district.
    const children: Record<string, string[]> = {
      state: ['stateId', 'districtId', 'cityId'], district: ['districtId', 'cityId'], city: ['cityId']
    };
    children[level].forEach((n) => this.c(n).setValue(null));

    if (!parentId) return;
    switch (level) {
      case 'state':
        this.service.states(parentId).subscribe((rows) => {
          this.states.set(rows);
          this.preselect('stateId', rows, DEFAULT_STATE);   // ...and Maharashtra within India
        });
        break;
      case 'district': this.service.districts(parentId).subscribe((rows) => this.districts.set(rows)); break;
      case 'city': this.service.cities(parentId).subscribe((rows) => this.cities.set(rows)); break;
    }
  }

  /** Selects the row named `name` (case-insensitive) when the control is still empty. */
  private preselect(control: string, rows: GeographyOption[], name: string): void {
    if (this.c(control).value) return;
    // Labels arrive as "India (IN)" — the name with its code appended — so match the name part.
    const hit = rows.find((r) => r.name.replace(/\s*\([^)]*\)\s*$/, '').trim().toLowerCase() === name);
    if (hit) this.c(control).setValue(hit.id);
  }

  /** Resolves the picked id back to the plain name the backend actually stores. */
  private nameOf(rows: GeographyOption[], id: string | null): string | null {
    return id ? (rows.find((r) => r.id === id)?.name ?? null) : null;
  }

  private hydrate(b: BranchResponse): void {
    if (this.hydrated()) return;
    this.form.patchValue({
      branchCode: b.branchCode ?? '', branchName: b.branchName ?? '', branchType: b.branchType,
      email: b.email ?? '', mobile: b.mobile ?? '', alternateMobile: b.alternateMobile ?? '',
      addressLine1: b.addressLine1 ?? '', addressLine2: b.addressLine2 ?? '',
      country: b.country ?? '', state: b.state ?? '', city: b.city ?? '',
      district: b.district ?? '', taluka: b.taluka ?? '', postalCode: b.postalCode ?? '',
      latitude: b.latitude ?? null, longitude: b.longitude ?? null,
      openingTime: hm(b.openingTime), closingTime: hm(b.closingTime),
      workingDays: b.workingDays ? b.workingDays.split(',').map((d) => d.trim().toUpperCase()).filter(Boolean) : [],
      allowBooking: b.allowBooking, allowDelivery: b.allowDelivery, allowPickup: b.allowPickup,
      allowManifest: b.allowManifest, allowCashCollection: b.allowCashCollection, allowWallet: b.allowWallet,
      instantCommission: b.instantCommission,
      remarks: b.remarks ?? '',
      gstNumber: b.gstNumber ?? '', panNumber: b.panNumber ?? '',
      gstPercentage: b.gstPercentage, commissionOnOtherCharges: b.commissionOnOtherCharges,
      commissionOnBasicFreight: b.commissionOnBasicFreight,
      companyServiceChargePercentage: b.companyServiceChargePercentage,
      drsChargePerQty: b.drsChargePerQty,
      deliveryCommissionRatePerKg: b.deliveryCommissionRatePerKg,
      deliveryCommissionMinWeightKg: b.deliveryCommissionMinWeightKg,
      odaChargeAmount: b.odaChargeAmount ?? 0,
      rateLevel: b.rateLevel ?? 'SELF', homeDistrictId: b.homeDistrictId ?? null,
      rateType: b.rateType ?? 'PER_KG'
    }, { emitEvent: false });
    this.form.markAsPristine();
    this.hydrated.set(true);
    untracked(() => {
      this.revision.update((n) => n + 1);
      this.showSavedHomeDistrict(b);
    });
  }

  private build(): FormGroup {
    return this.fb.group({
      branchCode: ['', [Validators.required, Validators.pattern(CODE)]],
      branchName: ['', [Validators.required, Validators.maxLength(150)]],
      branchType: [null as BranchType | null, Validators.required],
      managerId: [null as string | null],
      email: ['', [emailish, Validators.maxLength(255)]],
      mobile: ['', Validators.pattern(PHONE)],
      alternateMobile: ['', Validators.pattern(PHONE)],
      addressLine1: ['', Validators.maxLength(255)],
      addressLine2: ['', Validators.maxLength(255)],
      country: ['', Validators.maxLength(100)],
      state: ['', Validators.maxLength(100)],
      city: ['', Validators.maxLength(100)],
      district: ['', Validators.maxLength(100)],
      countryId: [null as string | null],
      stateId: [null as string | null],
      districtId: [null as string | null],
      cityId: [null as string | null],
      taluka: ['', Validators.maxLength(100)],
      postalCode: ['', Validators.maxLength(20)],
      latitude: [null as number | null, [Validators.min(-90), Validators.max(90)]],
      longitude: [null as number | null, [Validators.min(-180), Validators.max(180)]],
      openingTime: [''],
      closingTime: [''],
      workingDays: [[] as string[]],
      allowBooking: [true], allowDelivery: [true], allowPickup: [true],
      allowManifest: [true], allowCashCollection: [true], allowWallet: [true],
      instantCommission: [true],
      remarks: ['', Validators.maxLength(500)],
      gstNumber: ['', [Validators.pattern(GSTIN), Validators.maxLength(15)]],
      panNumber: ['', [Validators.pattern(PAN), Validators.maxLength(10)]],
      gstPercentage: [5, [Validators.required, Validators.min(0), Validators.max(100)]],
      commissionOnOtherCharges: [20, [Validators.required, Validators.min(0), Validators.max(100)]],
      commissionOnBasicFreight: [20, [Validators.required, Validators.min(0), Validators.max(100)]],
      companyServiceChargePercentage: [10, [Validators.required, Validators.min(0), Validators.max(100)]],
      drsChargePerQty: [1.5, [Validators.required, Validators.min(0)]],
      deliveryCommissionRatePerKg: [1.5, [Validators.required, Validators.min(0)]],
      deliveryCommissionMinWeightKg: [10, [Validators.required, Validators.min(0)]],
      odaChargeAmount: [150, [Validators.required, Validators.min(0)]],
      // CP only; homeStateId just narrows the district list and is never sent.
      rateType: ['PER_KG' as BranchRateType],
      rateLevel: ['SELF' as BranchRateLevel],
      homeStateId: [null as string | null],
      homeDistrictId: [null as string | null],
      // Create-only. Kept as a group so the payload maps straight onto BranchUserRequest;
      // no minimum length on the password — the server's policy owns that rule and its
      // message names the one that failed.
      branchUser: this.fb.group({
        firstName: ['', Validators.maxLength(100)],
        lastName: ['', Validators.maxLength(100)],
        password: ['', Validators.maxLength(128)]
      })
    });
  }

  protected submit(): void {
    if (this.form.invalid || this.needsHomeDistrict()) { this.form.markAllAsTouched(); this.revealErrors(); this.notify.error(this.form.invalid ? formProblems(this.form) : 'Pick the home district.'); return; }
    const v = this.form.getRawValue();
    const trim = (s: string | null) => (s && s.trim() ? s.trim() : null);
    const days: string[] = v.workingDays ?? [];

    const common = {
      branchName: v.branchName.trim(), branchType: v.branchType as BranchType,
      email: trim(v.email), mobile: trim(v.mobile), alternateMobile: trim(v.alternateMobile),
      addressLine1: trim(v.addressLine1), addressLine2: trim(v.addressLine2),
      country: trim(v.country), state: trim(v.state), city: trim(v.city),
      district: trim(v.district), taluka: trim(v.taluka), postalCode: trim(v.postalCode),
      latitude: v.latitude === null || v.latitude === '' ? null : Number(v.latitude),
      longitude: v.longitude === null || v.longitude === '' ? null : Number(v.longitude),
      openingTime: trim(v.openingTime), closingTime: trim(v.closingTime),
      workingDays: days.length ? days.join(',') : null,
      allowBooking: !!v.allowBooking, allowDelivery: !!v.allowDelivery, allowPickup: !!v.allowPickup,
      allowManifest: !!v.allowManifest, allowCashCollection: !!v.allowCashCollection, allowWallet: !!v.allowWallet,
      instantCommission: !!v.instantCommission,
      remarks: trim(v.remarks),
      gstNumber: trim(v.gstNumber)?.toUpperCase() ?? null,
      panNumber: trim(v.panNumber)?.toUpperCase() ?? null,
      gstPercentage: Number(v.gstPercentage),
      commissionOnOtherCharges: Number(v.commissionOnOtherCharges),
      commissionOnBasicFreight: Number(v.commissionOnBasicFreight),
      companyServiceChargePercentage: Number(v.companyServiceChargePercentage),
      drsChargePerQty: Number(v.drsChargePerQty),
      deliveryCommissionRatePerKg: Number(v.deliveryCommissionRatePerKg),
      deliveryCommissionMinWeightKg: Number(v.deliveryCommissionMinWeightKg),
      odaChargeAmount: Number(v.odaChargeAmount),
      ...(this.isAdmin && v.branchType === 'CP'
        ? { rateLevel: v.rateLevel as BranchRateLevel, homeDistrictId: v.homeDistrictId as string | null }
        : {}),
      // Admin only (null on a non-admin's save keeps the stored one); a non-CP is always per kg.
      ...(this.isAdmin ? { rateType: (v.branchType === 'CP' ? v.rateType : 'PER_KG') as BranchRateType } : {})
    };

    if (this.isCreate()) {
      this.saved.emit({
        branchCode: v.branchCode.trim(), ...common,
        branchUser: branchUser(v.branchUser, trim, trim(v.email), trim(v.mobile))
      });
    } else {
      this.saved.emit({ branchCode: v.branchCode.trim(), ...common, version: this.branch()!.version });
    }
  }
}

/**
 * The user block, or null when the administrator filled none of it in — an all-null object
 * and an absent one mean the same thing to the backend, and sending the object anyway would
 * suggest a choice nobody made.
 */
function branchUser(v: Record<string, string | null>,
                    trim: (s: string | null) => string | null,
                    contactEmail: string | null, contactMobile: string | null): BranchUserRequest | null {
  // Login email and mobile are always the branch's Contact details — one identity, not two.
  const block: BranchUserRequest = {
    email: contactEmail, firstName: trim(v['firstName']), lastName: trim(v['lastName']),
    mobile: contactMobile, password: v['password']?.trim() || null
  };
  return Object.values(block).some((x) => x !== null) ? block : null;
}

/** Backend LocalTime often serialises as HH:mm:ss; the <input type=time> wants HH:mm. */
function hm(t?: string | null): string { return t ? t.slice(0, 5) : ''; }
