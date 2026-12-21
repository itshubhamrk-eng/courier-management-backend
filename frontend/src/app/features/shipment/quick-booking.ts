import { cleanMobile } from '@shared/utils/mobile.util';
import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { PermissionService } from '@core/auth/permission.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DecimalPipe, NgTemplateOutlet } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { Observable, Subject, catchError, debounceTime, forkJoin, map, of, switchMap } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { ConsigneeFill, consigneeFromCustomer, consignorFromCustomer, senderPincodeOnClientPick } from './consignee-from-customer.util';
import { INVOICE_TEXT_MAX, InvoiceLine, invoiceNumberText, invoiceTotal } from './invoice-lines.util';
import { ewayBillRequired, QuickEwayBill, quickEwayBillBlock, quickGstBlock, quickGstReason } from './quick-booking-gst.util';
import { CustomerService } from '@features/customer/customer.service';
import { BusinessCustomerService } from '@features/business-customer/business-customer.service';
import { SettingsService } from '@features/settings/settings.service';
import { CustomerResponse } from '@core/models/customer.model';
import { CreateShipmentRequest, PricingResponse } from '@core/models/shipment.model';
import { FreightCalculationResponse } from '@core/models/district-level-freight.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { ShipmentService } from './shipment.service';
import { FreightCalculationService } from './freight-calculation.service';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { printShipmentCopies } from './shipment-copy-print.util';
import { customerLabel } from '@shared/utils/customer-label';

type ParcelType = 'DOCUMENT' | 'PARCEL';
type LockKey = 'client' | 'consignor' | 'senderPincode' | 'parcelType'
  | 'pieces' | 'weight' | 'consignee' | 'receiverPincode' | 'address' | 'phone' | 'declared' | 'invoice' | 'service';

interface RateOutcome { rates: ServiceRate[]; error: string | null; }
interface ServiceRate { id: string; label: string; net: number | null; error: string | null; }

/** Batch fields — kept for every parcel until unlocked. */
const BATCH_LOCKS: LockKey[] = ['client', 'consignor', 'senderPincode', 'parcelType'];

/**
 * Quick Booking — a rapid-entry counter screen for booking many parcels in a row for one
 * credit client. The left "Batch" panel (client, consignor, sender pincode, parcel type)
 * is locked by default and carried to every parcel; the right "This parcel" panel is
 * cleared after each booking unless an individual field is locked. Uses the same pricing,
 * freight and `POST /shipments` calls as the full booking screen — nothing new server-side.
 */
@Component({
  selector: 'app-quick-booking',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, DecimalPipe, NgTemplateOutlet, ActAsBranch, RouterLink],
  template: `
    <div class="qb-top"><app-act-as-branch label="Book as branch / hub" /><a routerLink="/shipments/bulk" class="qb-bulk">Bulk upload</a></div>
    <div class="qb" (keydown)="onKey($event)">
      <!-- ───────── Batch ───────── -->
      <section class="card card--batch">
        <header class="card__head">
          <h2><mat-icon class="head-lock">lock</mat-icon> Batch</h2>
          <span class="muted">kept for every parcel</span>
        </header>

        <div class="fld">
          <label class="fld__l">Credit Client <b>*</b></label>
          <div class="row">
            <div class="grow pick">
              <input class="in" data-qb aria-label="Credit Client" autocomplete="off" placeholder="Type the client's name or code…"
                     [value]="clientText()" (input)="onClientInput($event)" (focus)="clientOpen.set(true)"
                     (blur)="closeClient()" />
              @if (clientOpen() && clientMatches().length) {
                <ul class="pick__list">
                  @for (c of clientMatches(); track c.value) {
                    <li (mousedown)="pickClient(c.value)">{{ c.label }}</li>
                  }
                </ul>
              }
            </div>
            <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'client' }" />
          </div>
        </div>

        <div class="fld">
          <label class="fld__l">Consignor Name <b>*</b></label>
          <div class="row">
            <input class="in grow" data-qb aria-label="Consignor Name" [value]="consignor()" (input)="consignor.set(val($event))" />
            <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'consignor' }" />
          </div>
        </div>

        <div class="fld">
          <label class="fld__l">Sender Pincode <b>*</b></label>
          <div class="row">
            <input class="in grow" data-qb aria-label="Sender Pincode" inputmode="numeric" maxlength="6" [value]="senderPincode()"
                   (input)="senderPincode.set(digits($event))" />
            <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'senderPincode' }" />
          </div>
        </div>

        <div class="fld">
          <label class="fld__l">Consignor Address</label>
          <textarea class="in in--area" aria-label="Consignor Address" placeholder="Filled from the client; edit if needed"
                    [value]="consignorAddress()" (input)="consignorAddress.set(val($event))"></textarea>
        </div>

        <div class="fld">
          <label class="fld__l">Parcel Type <b>*</b></label>
          <div class="row">
            <div class="grow seg">
              <button type="button" class="seg__b" [class.seg__b--on]="parcelType() === 'DOCUMENT'" (click)="parcelType.set('DOCUMENT')">
                <mat-icon>description</mat-icon> Document
              </button>
              <button type="button" class="seg__b" [class.seg__b--on]="parcelType() === 'PARCEL'" (click)="parcelType.set('PARCEL')">
                <mat-icon>inventory_2</mat-icon> Parcel
              </button>
            </div>
            <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'parcelType' }" />
          </div>
        </div>

        <button type="button" class="unlock-all" (click)="toggleAllBatch()">
          <mat-icon>{{ allBatchLocked() ? 'lock_open' : 'lock' }}</mat-icon>
          {{ allBatchLocked() ? 'Unlock all' : 'Lock all' }}
        </button>
      </section>

      <!-- ───────── This parcel ───────── -->
      <section class="card">
        <header class="card__head"><h2>This parcel</h2></header>

        <div class="grid3">
          <div class="fld">
            <label class="fld__l">Shipment No</label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Shipment No" placeholder="Auto if empty" maxlength="30" [value]="shipmentNo()"
                     (input)="shipmentNo.set(val($event))" />
            </div>
          </div>
          <div class="fld">
            <label class="fld__l">Pieces <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Pieces" inputmode="numeric" [value]="pieces()" (input)="pieces.set(digits($event))" />
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'pieces' }" />
            </div>
          </div>
          <div class="fld">
            <label class="fld__l">Weight (g) <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Weight (g)" inputmode="decimal" [value]="weight()" (input)="weight.set(num($event))" />
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'weight' }" />
            </div>
          </div>
        </div>

        <div class="grid2">
          <div class="fld">
            <label class="fld__l">Consignee Name <b>*</b></label>
            <div class="row">
              <div class="grow pick">
                <input class="in" data-qb aria-label="Consignee Name" autocomplete="off" placeholder="Type a name, or pick a TBB customer…"
                       [value]="consignee()" (input)="onConsigneeInput($event)" (focus)="consigneeOpen.set(true)" (blur)="closeConsignee()" />
                @if (consigneeOpen() && consigneeMatches().length) {
                  <ul class="pick__list">
                    @for (c of consigneeMatches(); track c.value) {
                      <li (mousedown)="pickConsignee(c.value)">{{ c.label }}</li>
                    }
                  </ul>
                }
              </div>
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'consignee' }" />
            </div>
          </div>
          <div class="fld">
            <label class="fld__l">Receiver Pincode <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Receiver Pincode" inputmode="numeric" maxlength="6" [value]="receiverPincode()"
                     (input)="onReceiverPincode($event)" />
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'receiverPincode' }" />
            </div>
            @if (areaMsg()) { <span class="hint">{{ areaMsg() }}</span> }
          </div>

          <div class="fld">
            <label class="fld__l">Address <b>*</b></label>
            <div class="row row--top">
              <textarea class="in in--area grow" data-qb aria-label="Address" data-multiline placeholder="Shift+Enter for a new line"
                        [value]="address()" (input)="address.set(val($event))"></textarea>
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'address' }" />
            </div>
          </div>
          <div class="fld">
            <label class="fld__l">Phone <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Phone" inputmode="numeric" placeholder="10-digit mobile" [value]="phone()" (input)="phone.set(mobile($event))" />
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'phone' }" />
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Declared Value (₹) <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Declared Value (₹)" inputmode="decimal" [value]="declared()" (input)="declared.set(num($event))" />
              <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'declared' }" />
            </div>
          </div>
          <div class="fld inv">
            <label class="fld__l">Invoices <span class="muted">(optional — values add up to Declared Value)</span></label>
            @for (l of invoices(); track $index; let i = $index) {
              <div class="row">
                <input class="in grow" data-qb [attr.aria-label]="'Invoice No ' + (i + 1)" placeholder="Invoice No" maxlength="50"
                       [value]="l.no" (input)="setInvoice(i, 'no', val($event))" />
                <input class="in grow" data-qb [attr.aria-label]="'Invoice Value ' + (i + 1)" placeholder="Value ₹" inputmode="decimal"
                       [value]="l.value" (input)="setInvoice(i, 'value', num($event))" />
                @if (invoices().length > 1) {
                  <button class="icon-btn" type="button" aria-label="Remove invoice" (click)="removeInvoice(i)"><mat-icon>close</mat-icon></button>
                }
                @if (i === invoices().length - 1) {
                  <button class="icon-btn" type="button" aria-label="Add invoice" title="Add another invoice" (click)="addInvoice()"><mat-icon>add</mat-icon></button>
                  <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'invoice' }" />
                }
              </div>
            }
          </div>
          @if (ewayRequired()) {
            <div class="fld inv">
              <label class="fld__l">E-Way Bill <span class="muted">(needed above ₹{{ ewayThreshold() }}; leave the number blank to have it made after booking)</span></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="E-Way Bill No" placeholder="E-Way Bill No (if the consignor made it)" inputmode="numeric" maxlength="14"
                       [value]="eway().ewayBillNumber" (input)="setEway('ewayBillNumber', val($event))" />
                <input class="in grow" data-qb aria-label="Invoice Date" type="date" [value]="eway().invoiceDate" (input)="setEway('invoiceDate', val($event))" />
              </div>
              @if (!eway().ewayBillNumber.trim()) {
                <div class="row">
                  <input class="in grow" data-qb aria-label="HSN Code" placeholder="HSN Code *" inputmode="numeric" maxlength="8"
                         [value]="eway().hsnCode" (input)="setEway('hsnCode', val($event))" />
                </div>
              }
              <div class="row">
                <input class="in grow" data-qb aria-label="Consignor GSTIN" placeholder="Consignor GSTIN (blank or URP)" maxlength="15"
                       [value]="eway().consignorGstin" (input)="setEway('consignorGstin', val($event))" />
                <input class="in grow" data-qb aria-label="Consignee GSTIN" placeholder="Consignee GSTIN (blank or URP)" maxlength="15"
                       [value]="eway().consigneeGstin" (input)="setEway('consigneeGstin', val($event))" />
              </div>
            </div>
          }
          @if (gstReason(); as r) { <p class="err">{{ r }}</p> }
        </div>

        <div class="fld">
          <label class="fld__l">Service <b>*</b></label>
          <div class="row row--top">
            <div class="grow">
              @if (!readyForRates()) {
                <p class="muted">Enter the client, receiver pincode, pieces and weight to see the rate of every service.</p>
              } @else if (ratesLoading()) {
                <p class="muted">Calculating rates…</p>
              } @else if (ratesError()) {
                <p class="err">{{ ratesError() }}</p>
              } @else {
                <div class="svc">
                  @for (s of rates(); track s.id) {
                    <button type="button" class="svc__b" [class.svc__b--on]="serviceId() === s.id" [disabled]="s.net === null"
                            (click)="serviceId.set(s.id)" [title]="s.error ?? ''">
                      <span class="svc__n">{{ s.label }}</span>
                      <span class="svc__p">{{ s.net === null ? 'n/a' : '₹ ' + (s.net | number: '1.2-2') }}</span>
                    </button>
                  }
                </div>
              }
            </div>
            <ng-container *ngTemplateOutlet="lockBtn; context: { k: 'service' }" />
          </div>
        </div>

        <footer class="foot">
          <span class="muted">Enter → next field · Ctrl+Enter → Book &amp; Print</span>
          <div class="foot__btns">
            <button type="button" class="book book--plain" [disabled]="submitting() || !canBook()" (click)="book(false)">
              <mat-icon>check</mat-icon> Book
            </button>
            <button type="button" class="book" [disabled]="submitting() || !canBook()" (click)="book(true)">
              <mat-icon>print</mat-icon> {{ submitting() ? 'Booking…' : 'Book & Print' }}
            </button>
          </div>
        </footer>
      </section>
    </div>

    <ng-template #lockBtn let-k="k">
      <button type="button" class="lock" [class.lock--on]="isLocked(k)" (click)="toggleLock(k)"
              [attr.aria-pressed]="isLocked(k)" [attr.aria-label]="isLocked(k) ? 'Unlock field' : 'Keep for next parcel'"
              tabindex="-1">
        <mat-icon>{{ isLocked(k) ? 'lock' : 'lock_open' }}</mat-icon>
      </button>
    </ng-template>
  `,
  styles: [`
    :host { display:block; }
    .qb-top { margin-bottom:16px; display:flex; align-items:center; justify-content:space-between; gap:12px; }
    .qb-bulk { font-weight:600; }
    .qb { --rose:#c8304b; --rose-d:#a3223a; --ink:#1d1b3a; --sub:#55527a; --line:#e3e1ec;
          display:grid; grid-template-columns:minmax(300px,360px) 1fr; gap:24px; align-items:start;
          font-family:'Outfit','Inter',sans-serif; color:var(--ink); }
    @media (max-width: 900px) { .qb { grid-template-columns:1fr; } }
    .card { background:#fff; border:1px solid var(--line); border-radius:22px; padding:24px 26px; box-shadow:0 6px 24px rgba(40,30,80,.05); }
    .card--batch { background:linear-gradient(#fff4f6,#fdeef1); border-color:#f3c1cb; }
    .card__head { display:flex; align-items:center; justify-content:space-between; margin-bottom:18px; }
    .card__head h2 { margin:0; font-size:22px; font-weight:700; display:flex; align-items:center; gap:10px; }
    .head-lock { color:var(--rose); }
    .muted { color:var(--sub); font-size:14px; margin:0; }
    .err { color:#b3261e; font-size:14px; margin:0; }
    .hint { font-size:12px; color:var(--sub); }
    .fld { display:flex; flex-direction:column; gap:6px; margin-bottom:16px; min-width:0; }
    .fld__l { font-size:14px; font-weight:500; color:var(--sub); }
    .fld__l b { color:#b3261e; }
    .row { display:flex; align-items:center; gap:10px; }
    .row--top { align-items:flex-start; }
    .grow { flex:1; min-width:0; }
    .grid3 { display:grid; grid-template-columns:1.2fr 1fr 1.4fr; gap:0 18px; }
    .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:0 18px; }
    @media (max-width: 700px) { .grid3, .grid2 { grid-template-columns:1fr; } }
    .in { height:44px; padding:0 14px; border:1px solid var(--line); border-radius:14px; background:#fff;
          font:400 15px 'Inter',sans-serif; color:var(--ink); outline:none; width:100%; box-sizing:border-box; }
    .in:focus { border-color:var(--rose); box-shadow:0 0 0 3px rgba(200,48,75,.15); }
    .in--area { height:82px; padding:10px 14px; resize:vertical; }
    .pick { position:relative; }
    .pick__list { position:absolute; z-index:20; top:48px; left:0; right:0; margin:0; padding:4px; list-style:none; background:#fff;
                  border:1px solid var(--line); border-radius:14px; box-shadow:0 10px 30px rgba(40,30,80,.15); max-height:260px; overflow:auto; }
    .pick__list li { padding:9px 12px; border-radius:10px; cursor:pointer; font:400 14px 'Inter',sans-serif; }
    .pick__list li:hover { background:#fdeef1; }
    .lock { flex-shrink:0; width:44px; height:44px; border-radius:14px; border:1px solid var(--line); background:#fff;
            color:var(--sub); display:grid; place-items:center; cursor:pointer; }
    .lock mat-icon { font-size:20px; width:20px; height:20px; }
    .lock--on { background:var(--rose); border-color:var(--rose); color:#fff; }
    .icon-btn { flex-shrink:0; width:44px; height:44px; border-radius:14px; border:1px solid var(--line); background:#fff;
                color:var(--sub); display:grid; place-items:center; cursor:pointer; }
    .icon-btn:hover { color:var(--rose); border-color:var(--rose); }
    .icon-btn mat-icon { font-size:20px; width:20px; height:20px; }
    .inv { grid-column:1 / -1; }
    .inv .row + .row { margin-top:8px; }
    .seg { display:flex; gap:10px; }
    .seg__b { height:44px; padding:0 18px; border-radius:999px; border:1px solid var(--line); background:#fff; color:var(--ink);
              display:inline-flex; align-items:center; gap:8px; font:600 15px 'Outfit',sans-serif; cursor:pointer; }
    .seg__b mat-icon { font-size:18px; width:18px; height:18px; }
    .seg__b--on { border-color:var(--rose); color:var(--rose-d); box-shadow:0 0 0 1px var(--rose) inset; }
    .unlock-all { display:inline-flex; align-items:center; gap:6px; background:none; border:0; padding:4px 0; cursor:pointer;
                  color:var(--rose-d); font:600 16px 'Outfit',sans-serif; }
    .unlock-all mat-icon { font-size:20px; width:20px; height:20px; }
    .svc { display:flex; flex-wrap:wrap; gap:10px; }
    .svc__b { display:flex; flex-direction:column; align-items:flex-start; gap:2px; padding:10px 16px; min-width:150px; border-radius:14px;
              border:1px solid var(--line); background:#fff; cursor:pointer; font-family:inherit; text-align:left; }
    .svc__b:disabled { opacity:.5; cursor:not-allowed; }
    .svc__b--on { border-color:var(--rose); box-shadow:0 0 0 1px var(--rose) inset; background:#fff4f6; }
    .svc__n { font-weight:600; font-size:15px; }
    .svc__p { color:var(--sub); font:500 14px 'Inter',sans-serif; }
    .foot { display:flex; align-items:center; justify-content:space-between; gap:16px; margin-top:22px; flex-wrap:wrap; }
    .book { display:inline-flex; align-items:center; gap:8px; height:50px; padding:0 30px; border:0; border-radius:14px; cursor:pointer;
            color:#fff; font:700 18px 'Outfit',sans-serif; background:linear-gradient(#d23a55,#a3223a); box-shadow:0 6px 16px rgba(163,34,58,.35); }
    .book:disabled { opacity:.6; cursor:wait; }
    .book--plain { background:#fff; color:#a3223a; border:2px solid #d23a55; box-shadow:none; }
    .foot__btns { display:flex; gap:12px; flex-wrap:wrap; }
  `]
})
export class QuickBooking implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly masters = inject(MasterDataService);
  private readonly customers = inject(CustomerService);
  private readonly businessCustomers = inject(BusinessCustomerService);
  private readonly settings = inject(SettingsService);
  private readonly service = inject(ShipmentService);
  private readonly freight = inject(FreightCalculationService);
  private readonly printData = inject(ShipmentPrintDataService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly destroyRef = inject(DestroyRef);

  private readonly acting = inject(ActingBranchService);

  // Permission ticks: booking from this screen needs the Create box of the menu it was opened
  // from (route data `tick.menu`). A route without one (not on ticks yet) is not limited here.
  private readonly tickPerms = inject(PermissionService);
  private readonly bookingMenu: string | null = inject(ActivatedRoute).snapshot.data['tick']?.menu ?? null;
  protected readonly canBook = computed(() => !this.bookingMenu || this.tickPerms.can(this.bookingMenu, 'CREATE'));
  /** Own branch, or — for a branch-less admin — the branch picked in "Book as branch / hub". */
  private get myBranchId(): string | null { return this.acting.effectiveId(); }
  private firstBranchRun = true;
  private readonly branchSwitch = effect(() => {
    this.acting.effectiveId();
    if (this.firstBranchRun) { this.firstBranchRun = false; return; }
    untracked(() => { this.loadBranchContext(true); this.scheduleRates(); });
  });

  // ---- batch ----
  protected readonly clientText = signal('');
  private readonly clientId = signal('');
  protected readonly clientOpen = signal(false);
  private readonly clientOptions = signal<SelectOption[]>([]);
  protected readonly consignor = signal('');
  protected readonly senderPincode = signal('');
  protected readonly parcelType = signal<ParcelType>('PARCEL');
  private consignorMobile = '';
  protected readonly consignorAddress = signal('');
  private paymentModeId: string | null = null;

  // ---- parcel ----
  protected readonly shipmentNo = signal('');
  protected readonly pieces = signal('1');
  protected readonly weight = signal('');
  protected readonly consignee = signal('');
  protected readonly consigneeOpen = signal(false);
  protected readonly invoices = signal<InvoiceLine[]>([{ no: '', value: '' }]);
  /** TBB customers matching the typed consignee name; shown only while typing. */
  protected readonly consigneeMatches = computed(() => {
    const q = this.consignee().trim().toLowerCase();
    return q ? this.clientOptions().filter((o) => o.label.toLowerCase().includes(q)).slice(0, 10) : [];
  });
  protected readonly receiverPincode = signal('');
  protected readonly address = signal('');
  protected readonly phone = signal('');
  protected readonly declared = signal('');
  /** Company Settings → E-Way Bill threshold; null until loaded (then nothing is enforced here). */
  protected readonly ewayThreshold = signal<number | null>(null);
  protected readonly eway = signal<QuickEwayBill>(emptyEway());
  protected readonly ewayRequired = computed(() => ewayBillRequired(Number(this.declared()) || null, this.ewayThreshold()));
  protected readonly gstReason = computed(() =>
    quickGstReason(this.ewayRequired(), this.invoices(), Number(this.declared()) || null, this.eway()));
  protected readonly serviceId = signal<string | null>(null);

  // ---- derived / remote ----
  protected readonly areaMsg = signal<string | null>(null);
  private areaId: string | null = null;
  protected readonly rates = signal<ServiceRate[]>([]);
  protected readonly ratesLoading = signal(false);
  protected readonly ratesError = signal<string | null>(null);
  protected readonly submitting = signal(false);
  private freightCalc: FreightCalculationResponse | null = null;

  private serviceTypes: SelectOption[] = [];
  private paymentModes: SelectOption[] = [];
  private gstPct = 18;
  private minWeightKg: number | null = null;
  private toPayCharge = 0;
  private roundOffRule = 'NEAREST_ONE';

  /** Locks start with the whole Batch panel locked, matching the screen design. */
  private readonly locks = signal<Set<LockKey>>(new Set(BATCH_LOCKS));
  protected isLocked(k: LockKey): boolean { return this.locks().has(k); }
  protected readonly allBatchLocked = computed(() => BATCH_LOCKS.every((k) => this.locks().has(k)));

  private readonly rateTrigger$ = new Subject<void>();
  private readonly areaTrigger$ = new Subject<string>();

  protected readonly clientMatches = computed(() => {
    const q = this.clientText().trim().toLowerCase();
    const all = this.clientOptions();
    return (q && !this.clientId() ? all.filter((o) => o.label.toLowerCase().includes(q)) : all).slice(0, 10);
  });

  /** Weight is typed in grams; the engine works in kg. */
  private weightKg(): number { return (Number(this.weight()) || 0) / 1000; }
  private chargeableKg(): number {
    const w = this.weightKg();
    return this.minWeightKg == null ? w : Math.max(w, this.minWeightKg);
  }

  protected readyForRates(): boolean {
    return !!(this.clientId() && /^\d{6}$/.test(this.receiverPincode()) && /^\d{6}$/.test(this.senderPincode())
      && (Number(this.pieces()) || 0) > 0 && this.weightKg() > 0);
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Operations' }, { label: 'Quick Booking' }]);

    this.businessCustomers.businessCustomers().subscribe({
      next: (p) => this.clientOptions.set(p.content.map((c) => ({ value: c.id, label: customerLabel(c) }))),
      error: () => this.notify.error('Could not load credit clients.')
    });
    this.masters.options('service-types').subscribe((o) => this.serviceTypes = o);
    this.masters.options('payment-modes').subscribe((o) => this.paymentModes = o);
    this.loadBranchContext(false);
    this.settings.get().subscribe((d) => {
      const s = (d as { shipment?: { defaultChargeableWeightKg?: number; toPayCharge?: number };
        finance?: { roundOffRule?: string } });
      if (s.shipment?.defaultChargeableWeightKg != null) this.minWeightKg = Number(s.shipment.defaultChargeableWeightKg);
      if (s.shipment?.toPayCharge != null) this.toPayCharge = Number(s.shipment.toPayCharge);
      if (s.finance?.roundOffRule) this.roundOffRule = s.finance.roundOffRule;
      const eway = (d as { ewayBill?: { ewayBillMandatoryValue?: number } }).ewayBill;
      if (eway?.ewayBillMandatoryValue != null) this.ewayThreshold.set(Number(eway.ewayBillMandatoryValue));
    });

    // Receiver pincode → its areas (primary one is used for freight, as the full screen does).
    this.areaTrigger$.pipe(
      debounceTime(300),
      switchMap((code) => {
        if (!/^\d{6}$/.test(code)) return of({ code, rows: null });
        return this.masters.list(MASTER_DEFINITIONS['pincodes'], { page: 0, size: 5, search: code }).pipe(
          switchMap((page) => {
            const match = page.content.find((r) => r.code === code);
            return match ? this.masters.pincodeAreas(match.id) : of(null);
          }),
          catchError(() => of(null)),
          map((rows) => ({ code, rows }))
        );
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(({ code, rows }) => {
      if (code !== this.receiverPincode()) return;
      const primary = rows?.find((r) => r.primary) ?? rows?.[0];
      this.areaId = primary?.areaId ?? null;
      this.areaMsg.set(/^\d{6}$/.test(code) && !rows?.length ? 'No areas found for this pincode.' : null);
      this.scheduleRates();
    });

    this.rateTrigger$.pipe(
      debounceTime(500),
      switchMap(() => this.loadRates$()),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe((out) => {
      this.ratesLoading.set(false);
      this.rates.set(out.rates);
      this.ratesError.set(out.error);
      const cur = this.serviceId();
      if (!out.rates.some((r) => r.id === cur && r.net !== null)) {
        this.serviceId.set(out.rates.find((r) => r.net !== null)?.id ?? null);
      }
    });
  }

  private loadBranchContext(force: boolean): void {
    const id = this.myBranchId;
    this.masters.branchDirectory().subscribe((list) => {
      const mine = list.find((b) => b.id === id);
      // The hub's pincode is only a default: a picked Credit Client's own pincode wins.
      if (mine?.postalCode && ((force && !this.clientId()) || !this.senderPincode())) this.senderPincode.set(mine.postalCode);
      if (mine?.gstPercentage != null) this.gstPct = mine.gstPercentage;
    });
  }

  // ---- input helpers -------------------------------------------------------
  protected val(e: Event): string { return (e.target as HTMLInputElement).value; }
  /** Mobile: digits only, at most 10 (a pasted +91 / leading 0 is dropped). */
  protected mobile(e: Event): string {
    const el = e.target as HTMLInputElement;
    const v = cleanMobile(el.value);
    if (v !== el.value) el.value = v;
    return v;
  }

  protected digits(e: Event): string {
    const el = e.target as HTMLInputElement;
    const v = el.value.replace(/\D/g, '');
    if (v !== el.value) el.value = v;
    this.scheduleRates();
    return v;
  }
  protected num(e: Event): string {
    const el = e.target as HTMLInputElement;
    const v = el.value.replace(/[^0-9.]/g, '');
    if (v !== el.value) el.value = v;
    this.scheduleRates();
    return v;
  }

  protected onReceiverPincode(e: Event): void {
    const v = this.digits(e);
    this.receiverPincode.set(v);
    this.areaId = null;
    this.areaMsg.set(null);
    this.areaTrigger$.next(v);
  }

  private scheduleRates(): void {
    this.freightCalc = null;
    this.rateTrigger$.next();
  }

  // ---- client ----------------------------------------------------------------
  protected onClientInput(e: Event): void {
    this.clientText.set(this.val(e));
    this.clientOpen.set(true);
    if (this.clientId()) { this.clientId.set(''); this.scheduleRates(); }
  }
  protected closeClient(): void { setTimeout(() => this.clientOpen.set(false), 150); }

  protected pickClient(id: string): void {
    const opt = this.clientOptions().find((o) => o.value === id);
    if (!opt) return;
    this.clientText.set(opt.label);
    this.clientId.set(id);
    this.clientOpen.set(false);
    this.customers.get(id).subscribe({
      next: (c: CustomerResponse) => {
        if (!this.isLocked('consignor') || !this.consignor()) this.consignor.set(c.displayName);
        this.consignorMobile = c.mobile;
        // The credit client is the consignor: its GSTIN goes on the E-Way Bill unless one is typed.
        if (c.gstNumber && !this.eway().consignorGstin.trim()) this.setEway('consignorGstin', c.gstNumber);
        const from = consignorFromCustomer(c);
        if (!this.isLocked('consignor') || !this.consignorAddress()) this.consignorAddress.set(from.address);
        this.pincodeOf(from).subscribe((code) => {
          const next = senderPincodeOnClientPick(code, this.senderPincode());
          this.senderPincode.set(next.pincode);
          if (next.missing) this.notify.error(`No pincode on file for ${c.displayName} — check the Sender Pincode.`);
          this.scheduleRates();
        });
        const codes = ({ CREDIT: ['TBB'], TOPAY: ['TOPAY', 'TO_PAY'], PAID: ['PAID'] } as Record<string, string[]>)[c.defaultPaymentMode ?? ''] ?? ['TBB'];
        this.paymentModeId = this.paymentModes.find((o) => codes.some((code) => o.label.toUpperCase().endsWith(`(${code})`)))?.value ?? null;
        this.scheduleRates();
      },
      error: () => this.notify.error('Could not load that client.')
    });
  }

  // ---- E-Way Bill --------------------------------------------------------------
  protected setEway(key: keyof QuickEwayBill, v: string): void {
    this.eway.update((e) => ({ ...e, [key]: v }));
  }

  // ---- invoices --------------------------------------------------------------
  protected setInvoice(i: number, key: keyof InvoiceLine, v: string): void {
    this.invoices.update((ls) => ls.map((l, j) => (j === i ? { ...l, [key]: v } : l)));
    if (key === 'value') {
      const total = invoiceTotal(this.invoices());
      if (total > 0) this.declared.set(String(Math.round(total * 100) / 100));
    }
  }
  protected addInvoice(): void {
    this.invoices.update((ls) => [...ls, { no: '', value: '' }]);
    setTimeout(() => {
      const ins = this.host.nativeElement.querySelectorAll<HTMLInputElement>('[aria-label^="Invoice No "]');
      ins[ins.length - 1]?.focus();
    });
  }
  protected removeInvoice(i: number): void {
    this.invoices.update((ls) => ls.filter((_, j) => j !== i));
    const total = invoiceTotal(this.invoices());
    if (total > 0) this.declared.set(String(Math.round(total * 100) / 100));
  }

  /** The 6-digit pincode of a filled address: looked up from its pincode master id, else the
   *  billing pincode; null when neither gives a valid code. */
  private pincodeOf(f: ConsigneeFill): Observable<string | null> {
    const valid = (v: unknown) => (typeof v === 'string' && /^\d{6}$/.test(v) ? v : null);
    if (!f.pincodeId) return of(valid(f.pincode));
    return this.masters.get(MASTER_DEFINITIONS['pincodes'], f.pincodeId).pipe(
      map((rec) => valid(rec['code']) ?? valid(f.pincode)),
      catchError(() => of(valid(f.pincode)))
    );
  }

  // ---- consignee -------------------------------------------------------------
  protected onConsigneeInput(e: Event): void { this.consignee.set(this.val(e)); this.consigneeOpen.set(true); }
  protected closeConsignee(): void { setTimeout(() => this.consigneeOpen.set(false), 150); }

  /** A TBB customer as consignee: fills name, address, pincode (and its area) and phone. */
  protected pickConsignee(id: string): void {
    this.consigneeOpen.set(false);
    this.customers.get(id).subscribe({
      next: (c: CustomerResponse) => {
        const fill = consigneeFromCustomer(c);
        this.consignee.set(fill.name);
        if (fill.address) this.address.set(fill.address);
        if (fill.phone) this.phone.set(fill.phone);
        this.pincodeOf(fill).subscribe((code) => {
          if (!code) { this.notify.error(`No pincode on file for ${fill.name} — type the receiver pincode.`); return; }
          this.receiverPincode.set(code); this.areaId = null; this.areaMsg.set(null); this.areaTrigger$.next(code);
        });
      },
      error: () => this.notify.error('Could not load that customer.')
    });
  }

  // ---- locks -----------------------------------------------------------------
  protected toggleLock(k: LockKey): void {
    const s = new Set(this.locks());
    if (s.has(k)) s.delete(k); else s.add(k);
    this.locks.set(s);
  }
  protected toggleAllBatch(): void {
    const s = new Set(this.locks());
    const lock = !this.allBatchLocked();
    BATCH_LOCKS.forEach((k) => (lock ? s.add(k) : s.delete(k)));
    this.locks.set(s);
  }

  // ---- rates -----------------------------------------------------------------
  private round(amount: number): number {
    switch (this.roundOffRule) {
      case 'NEAREST_ONE': return Math.round(amount);
      case 'NEAREST_FIVE': return Math.round(amount / 5) * 5;
      case 'NEAREST_TEN': return Math.round(amount / 10) * 10;
      default: return Math.round(amount * 100) / 100;
    }
  }

  /** Approximates the full screen's net amount (engine net + freight/ODA deltas + zone extras, each taxed). */
  private estimate(p: PricingResponse, f: FreightCalculationResponse, toPay: boolean): number {
    const g = this.gstPct / 100;
    const b = p.chargeBreakup;
    const freightDelta = f.baseFreight - b.freight;
    const odaDelta = (f.odaCharge ?? 0) - b.odaCharge;
    const extra = f.customerExtraCharges ?? 0;
    const toPayCharge = toPay ? this.toPayCharge : 0;
    const pre = b.netAmount - b.roundOff + (freightDelta + odaDelta + extra + toPayCharge) * (1 + g);
    return this.round(pre);
  }

  private loadRates$(): Observable<RateOutcome> {
    if (!this.readyForRates()) return of({ rates: [] as ServiceRate[], error: null });
    if (!this.myBranchId) return of({ rates: [] as ServiceRate[], error: this.acting.canAct() ? 'Pick a branch above to book for.' : 'No branch is assigned to your account.' });
    if (!this.paymentModeId) {
      const fallback = this.paymentModes.find((o) => o.label.endsWith('(PAID)'))?.value ?? null;
      this.paymentModeId = fallback;
    }
    if (!this.paymentModeId) return of({ rates: [] as ServiceRate[], error: 'No payment mode is configured.' });

    this.ratesLoading.set(true);
    const chargeable = this.chargeableKg();
    const pieces = Number(this.pieces()) || 1;
    const declared = Number(this.declared()) || null;
    const payId = this.paymentModeId;
    const toPay = (this.paymentModes.find((o) => o.value === payId)?.label ?? '').endsWith('(TO_PAY)');

    const freight$ = this.freight.calculate({
      bookingBranchId: this.myBranchId, destinationPincode: this.receiverPincode(), destinationAreaId: this.areaId,
      chargeableWeight: chargeable, businessCustomerId: this.clientId() || null, declaredValue: declared
    });

    return freight$.pipe(
      switchMap((f) => {
        this.freightCalc = f;
        return forkJoin(this.serviceTypes.map((s) =>
          this.service.preview({
            bookingBranchId: this.myBranchId as string, pickupPincode: this.senderPincode(), deliveryPincode: this.receiverPincode(),
            serviceTypeId: s.value, paymentModeId: payId, actualWeight: chargeable, totalActualWeight: this.weightKg(),
            declaredValue: declared, numberOfPackages: pieces
          }).pipe(
            map((p): ServiceRate => ({ id: s.value, label: s.label, net: this.estimate(p, f, toPay), error: null })),
            catchError((e: HttpErrorResponse) =>
              of<ServiceRate>({ id: s.value, label: s.label, net: null, error: e?.error?.message ?? 'Could not price this service.' }))
          )
        )).pipe(map((rates): RateOutcome => ({ rates, error: null })));
      }),
      catchError((e: HttpErrorResponse) => {
        this.freightCalc = null;
        return of<RateOutcome>({ rates: [], error: (e?.error?.message as string) ?? 'Could not calculate freight for this booking.' });
      })
    );
  }

  // ---- keyboard ---------------------------------------------------------------
  protected onKey(e: KeyboardEvent): void {
    if (e.key !== 'Enter') return;
    const t = e.target as HTMLElement;
    if (e.ctrlKey || e.metaKey) { e.preventDefault(); this.book(); return; }
    if (!t.hasAttribute('data-qb')) return;
    if (t.hasAttribute('data-multiline') && e.shiftKey) return; // new line
    e.preventDefault();
    const fields = Array.from(this.host.nativeElement.querySelectorAll<HTMLElement>('[data-qb]'));
    const next = fields[fields.indexOf(t) + 1];
    if (next) next.focus(); else this.book();
  }

  private focusFirstOpen(): void {
    setTimeout(() => {
      const fields = Array.from(this.host.nativeElement.querySelectorAll<HTMLInputElement>('[data-qb]'));
      // Fields are in the same order as these keys.
      const order: (LockKey | 'shipmentNo')[] = ['client', 'consignor', 'senderPincode', 'shipmentNo', 'pieces', 'weight', 'consignee',
        'receiverPincode', 'address', 'phone', 'declared', 'invoice'];
      const idx = order.findIndex((k) => k === 'shipmentNo' || !this.isLocked(k));
      (fields[idx < 0 ? 0 : idx] ?? fields[0])?.focus();
    });
  }

  // ---- book ---------------------------------------------------------------------
  /** Books the parcel; prints its copies too when `print` (Book & Print, Enter, Ctrl+Enter). */
  protected book(print = true): void {
    if (this.submitting()) return;
    if (!this.canBook()) { this.notify.error('You do not have permission to book from this screen.'); return; }
    const missing: string[] = [];
    if (!this.clientId()) missing.push('Credit Client');
    if (!this.consignor().trim()) missing.push('Consignor Name');
    if (!/^\d{6}$/.test(this.senderPincode())) missing.push('Sender Pincode');
    if (!(Number(this.pieces()) > 0)) missing.push('Pieces');
    if (!(this.weightKg() > 0)) missing.push('Weight');
    if (!this.consignee().trim()) missing.push('Consignee Name');
    if (!/^\d{6}$/.test(this.receiverPincode())) missing.push('Receiver Pincode');
    if (!this.address().trim()) missing.push('Address');
    if (!this.phone().trim()) missing.push('Phone');
    if (!(Number(this.declared()) > 0)) missing.push('Declared Value');
    if (!this.serviceId()) missing.push('Service');
    if (missing.length) { this.notify.error(`Required: ${missing.join(', ')}.`); return; }
    const gstReason = this.gstReason();
    if (gstReason) { this.notify.error(gstReason); return; }
    const invoiceText = invoiceNumberText(this.invoices());
    if (invoiceText && invoiceText.length > INVOICE_TEXT_MAX) { this.notify.error('Too many invoices for one shipment — shorten the invoice numbers.'); return; }
    if (!this.myBranchId || !this.paymentModeId) { this.notify.error(this.myBranchId ? 'Payment mode is missing.' : 'Pick a branch to book for.'); return; }

    const declared = Number(this.declared());
    const pieces = Number(this.pieces());
    const isDoc = this.parcelType() === 'DOCUMENT';
    const body: CreateShipmentRequest = {
      bookingBranchId: this.myBranchId,
      manualShipmentNumber: this.shipmentNo().trim() || null,
      pickupPincode: this.senderPincode(), deliveryPincode: this.receiverPincode(),
      senderName: this.consignor().trim(), senderAddress: this.consignorAddress().trim() || this.consignor().trim(),
      senderContact: this.consignorMobile || this.phone(),
      receiverName: this.consignee().trim(), receiverAddress: this.address().trim(), receiverContact: this.phone(),
      serviceTypeId: this.serviceId() as string, paymentModeId: this.paymentModeId,
      shipmentType: isDoc ? 'DOCUMENT' : 'NON_DOCUMENT',
      declaredValue: declared, invoiceValue: declared, numberOfPackages: pieces,
      items: [{ itemName: isDoc ? 'Document' : 'Parcel', quantity: pieces, weight: this.weightKg(), declaredValue: declared,
        hsnCode: this.eway().hsnCode.trim() || null, quantityUnit: this.eway().hsnCode.trim() ? 'NOS' : null }],
      gst: quickGstBlock(this.invoices(), this.eway()),
      ewayBill: quickEwayBillBlock(this.ewayRequired(), this.invoices(), this.eway()),
      destinationAreaId: this.areaId, businessCustomerId: this.clientId(),
      invoiceNumber: invoiceText,
      deliveryType: 'DOOR'
    } as CreateShipmentRequest;

    this.submitting.set(true);
    this.service.create(body).subscribe({
      next: (s) => {
        this.submitting.set(false);
        this.notify.success(`Shipment ${s.shipmentNumber} booked.`);
        if (print) {
          this.printData.buildMany([s.id]).subscribe({
            next: (list) => printShipmentCopies(list),
            error: () => this.notify.error(`Shipment ${s.shipmentNumber} booked, but its print could not be prepared.`)
          });
        }
        this.resetParcel();
      },
      error: (err: HttpErrorResponse) => {
        this.submitting.set(false);
        const fieldErrors: { field: string; message: string }[] = err.error?.errors ?? [];
        const specific = fieldErrors.length
          ? fieldErrors.map((x) => `${x.field}: ${x.message}`).join('; ')
          : err.status >= 400 && err.status < 500 ? err.error?.message : null;
        this.notify.error(specific?.startsWith('Insufficient wallet balance')
          ? 'Insufficient wallet balance — recharge the wallet or use another payment mode.'
          : (specific ?? 'Could not book this shipment.'));
      }
    });
  }

  /** Clears every field that is not locked, ready for the next parcel. */
  private resetParcel(): void {
    const keep = (k: LockKey) => this.isLocked(k);
    if (!keep('client')) { this.clientText.set(''); this.clientId.set(''); this.paymentModeId = null; this.consignorMobile = ''; this.consignorAddress.set(''); }
    if (!keep('consignor')) this.consignor.set('');
    if (!keep('senderPincode')) this.senderPincode.set('');
    if (!keep('parcelType')) this.parcelType.set('PARCEL');
    this.shipmentNo.set(''); // a manual number can never repeat
    if (!keep('pieces')) this.pieces.set('1');
    if (!keep('weight')) this.weight.set('');
    if (!keep('consignee')) this.consignee.set('');
    if (!keep('receiverPincode')) { this.receiverPincode.set(''); this.areaId = null; this.areaMsg.set(null); }
    if (!keep('address')) this.address.set('');
    if (!keep('phone')) this.phone.set('');
    if (!keep('declared')) this.declared.set('');
    if (!keep('invoice')) this.invoices.set([{ no: '', value: '' }]);
    if (!keep('service')) this.serviceId.set(null);
    // An E-Way Bill number and HSN belong to one parcel; GSTINs follow their party's lock.
    const prev = this.eway();
    const fresh = emptyEway();
    this.eway.set({ ...fresh,
      invoiceDate: keep('invoice') ? prev.invoiceDate : fresh.invoiceDate,
      consignorGstin: keep('client') ? prev.consignorGstin : '',
      consigneeGstin: keep('consignee') ? prev.consigneeGstin : '' });
    this.rates.set([]);
    this.scheduleRates();
    this.focusFirstOpen();
  }
}

function emptyEway(): QuickEwayBill {
  const d = new Date();
  const iso = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  return { ewayBillNumber: '', invoiceDate: iso, consignorGstin: '', consigneeGstin: '', hsnCode: '' };
}
