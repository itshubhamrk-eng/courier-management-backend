import { cleanMobile } from '@shared/utils/mobile.util';
import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BookOnBehalf } from '@shared/components/book-on-behalf/book-on-behalf';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { PermissionService } from '@core/auth/permission.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DecimalPipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { Observable, Subject, catchError, debounceTime, forkJoin, map, of, switchMap } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { ConsigneeFill, consigneeFromCustomer, consignorFromCustomer, senderPincodeOnClientPick } from './consignee-from-customer.util';
import { INVOICE_TEXT_MAX, InvoiceLine, invoiceEwayError, invoiceEwayRequired, invoiceNumberText, invoiceTotal } from './invoice-lines.util';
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
import { isTbbLabel } from '@core/utils/tbb.util';
import { BOOKED_AT_OPTIONS, BookedAt } from '@core/utils/booked-at.util';
import { RATE_NOT_SET_BLOCKED, RATE_NOT_SET_LABEL, RATE_NOT_SET_NOTE, rateNotSetState } from '@core/utils/rate-not-set.util';


interface RateOutcome { rates: ServiceRate[]; error: string | null; }
/** `hidden`: a TBB client's price the server left out for this user (only Company Admin sees it) —
 *  bookable, shown as "Credit", never as an amount. */
interface ServiceRate { id: string; label: string; net: number | null; error: string | null; hidden?: boolean;
  /** No rate for this TBB client on this lane: bookable, saved as Rate Not Setup and priced later. */
  rateNotSet?: boolean; }

/** True when the server left this lane's money out for the signed-in user. */
export function rateHidden(p: { chargesHidden?: boolean } | null, f: { chargesHidden?: boolean } | null): boolean {
  return !!(p?.chargesHidden || f?.chargesHidden);
}

/** A service the user can pick: priced, or priced but hidden from them. */
export function rateUsable(r: { net: number | null; hidden?: boolean; rateNotSet?: boolean }): boolean {
  return r.net !== null || !!r.hidden || !!r.rateNotSet;
}

/**
 * Instant Booking (formerly Quick Booking) — a rapid-entry counter screen for booking many parcels in a row for one
 * credit client. Every booking is a parcel. The "From" column (client, consignor, sender pincode) is
 * carried to every parcel; the "To" and "Parcel" columns are cleared after each booking.
 * Uses the same pricing,
 * freight and `POST /shipments` calls as the full booking screen — nothing new server-side.
 */
@Component({
  selector: 'app-quick-booking',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, DecimalPipe, ActAsBranch, RouterLink, BookOnBehalf],
  template: `
    <div class="page">
    <header class="page__head">
      <div><h1 class="text-h1">Instant Booking</h1><p class="text-caption">Book parcel after parcel for one client — Enter moves to the next field.</p></div>
      <div class="page__actions"><app-act-as-branch label="Book as branch / hub" /><a routerLink="/shipments/bulk" class="qb-bulk">Bulk upload</a></div>
    </header>
    <div class="qb" (keydown)="onKey($event)">
      <div class="cols">
        <!-- ───────── 1 From (kept for every parcel) ───────── -->
        <section class="card card--from">
          <header class="card__head">
            <h2><span class="num">1</span> From</h2>
            <span class="muted keep">Kept for next parcel</span>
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
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Consignor Name <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Consignor Name" [value]="consignor()" (input)="consignor.set(val($event))" />
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Pincode <b>*</b></label>
            <div class="row">
              <input class="in grow" data-qb aria-label="Sender Pincode" inputmode="numeric" maxlength="6" [value]="senderPincode()"
                     (input)="senderPincode.set(digits($event))" />
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Address</label>
            <textarea class="in in--area" aria-label="Consignor Address" placeholder="Filled from the client; edit if needed"
                      [value]="consignorAddress()" (input)="consignorAddress.set(val($event))"></textarea>
          </div>

          @if (hubBooking()) {
            <div class="fld booked-at">
              <span class="fld__l">Booked at</span>
              <div class="row">
                @for (o of bookedAtOptions; track o.value) {
                  <label class="radio">
                    <input type="radio" name="qbBookedAt" [checked]="bookedAt() === o.value" (change)="bookedAt.set(o.value)" />
                    <span>{{ o.label }}</span>
                  </label>
                }
              </div>
            </div>
            <div class="fld on-behalf">
              <app-book-on-behalf [hubId]="bookingBranchId()" [branchId]="onBehalfOf()" (branchIdChange)="onBehalfChanged($event)" />
            </div>
          }
        </section>

        <!-- ───────── 2 To ───────── -->
        <section class="card">
          <header class="card__head"><h2><span class="num">2</span> To</h2></header>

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
            </div>
          </div>

          <div class="pair">
            <div class="fld">
              <label class="fld__l">Pincode <b>*</b></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="Receiver Pincode" inputmode="numeric" maxlength="6" [value]="receiverPincode()"
                       (input)="onReceiverPincode($event)" />
              </div>
            </div>
            <div class="fld">
              <label class="fld__l">Phone <b>*</b></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="Phone" inputmode="numeric" placeholder="10-digit mobile" [value]="phone()" (input)="phone.set(mobile($event))" />
              </div>
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Address <b>*</b></label>
            <div class="row row--top">
              <textarea class="in in--area grow" data-qb aria-label="Address" data-multiline placeholder="Shift+Enter for a new line"
                        [value]="address()" (input)="address.set(val($event))"></textarea>
            </div>
            @if (areaMsg()) { <span class="hint">{{ areaMsg() }}</span> }
          </div>
        </section>

        <!-- ───────── 3 Parcel ───────── -->
        <section class="card">
          <header class="card__head"><h2><span class="num">3</span> Parcel</h2></header>

          <div class="pair">
            <div class="fld">
              <label class="fld__l">Pieces <b>*</b></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="Pieces" inputmode="numeric" [value]="pieces()" (input)="pieces.set(digits($event))" />
              </div>
            </div>
            <div class="fld">
              <label class="fld__l">Weight (kg) <b>*</b></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="Weight (kg)" inputmode="decimal" [value]="weight()" (input)="onWeight($event)" />
              </div>
            </div>
          </div>

          <div class="pair">
            <div class="fld">
              <label class="fld__l">Declared Value (₹) <b>*</b></label>
              <div class="row">
                <input class="in grow" data-qb aria-label="Declared Value (₹)" inputmode="decimal" [value]="declared()" (input)="declared.set(num($event))" />
              </div>
            </div>
            <div class="fld">
              <label class="fld__l">Shipment No</label>
              <input class="in" data-qb aria-label="Shipment No" placeholder="Auto if empty" maxlength="30" [value]="shipmentNo()"
                     (input)="shipmentNo.set(val($event))" />
            </div>
          </div>

          <div class="fld">
            <label class="fld__l">Invoices <span class="muted">(optional — add up to Declared Value)</span></label>
            @for (l of invoices(); track $index; let i = $index) {
              <div class="inv-row">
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
                  }
                </div>
                <!-- Its own line: the Parcel column is narrow. -->
                <div class="row inv-eway">
                  <input class="in grow" data-qb [attr.aria-label]="'E-Way Bill No ' + (i + 1)" inputmode="numeric" maxlength="14"
                         [placeholder]="invoiceEwayRequired(l) ? 'E-Way Bill No *' : 'E-Way Bill No'"
                         [required]="invoiceEwayRequired(l)" [class.in--bad]="!!invoiceEwayError(l)"
                         [value]="l.eway ?? ''" (input)="setInvoice(i, 'eway', ewayDigits($event))" />
                </div>
                @if (invoiceEwayError(l); as err) { <p class="err inv-err">{{ err }}</p> }
              </div>
            }
          </div>

          @if (ewayRequired()) {
            <div class="fld eway">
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
        </section>
      </div>

      <!-- ───────── Service, total, book ───────── -->
      <footer class="bar">
        <span class="fld__l bar__l">Service <b>*</b></span>
        <div class="bar__svc">
          @if (!readyForRates()) {
            <p class="muted">Enter the client, receiver pincode, pieces and weight to see the rate of every service.</p>
          } @else if (ratesLoading()) {
            <p class="muted">Calculating rates…</p>
          } @else if (ratesError()) {
            <p class="err">{{ ratesError() }}</p>
          } @else {
            <div class="svc">
              @for (s of rates(); track s.id) {
                <button type="button" class="svc__b" [class.svc__b--on]="serviceId() === s.id" [disabled]="!usable(s)"
                        (click)="serviceId.set(s.id)" [title]="s.error ?? ''">
                  <span class="svc__n">{{ s.label }}</span>
                  <span class="svc__p">{{ s.rateNotSet ? rateNotSetLabel : s.hidden ? 'Credit' : s.net === null ? 'n/a' : '₹ ' + (s.net | number: '1.2-2') }}</span>
                </button>
              }
            </div>
            @if (anyRateNotSet()) { <p class="note">{{ rateNotSetNote }}</p> }
          }
        </div>
        @if (selectedNet(); as total) {
          <div class="total"><small>Total incl. GST</small><b>₹ {{ total | number: '1.2-2' }}</b></div>
        }
        <div class="bar__btns">
          <button type="button" class="book book--plain" [disabled]="submitting() || !canBook()" (click)="book(false)">
            <mat-icon>check</mat-icon> Book
          </button>
          <button type="button" class="book" [disabled]="submitting() || !canBook()" (click)="book(true)">
            <mat-icon>print</mat-icon> {{ submitting() ? 'Booking…' : 'Book & Print' }}
          </button>
        </div>
      </footer>
      <p class="muted keys">Enter → next field · Ctrl+Enter → Book &amp; Print</p>
    </div>
    </div>
  `,
  styles: [`
    :host { display:block; }
    .qb-bulk { font-weight:600; }
    .qb { --rose:#c8304b; --rose-d:#a3223a; --ink:#1d1b3a; --sub:#55527a; --line:#e3e1ec;
          font-family:'Outfit','Inter',sans-serif; color:var(--ink); }
    .cols { display:grid; grid-template-columns:repeat(3, minmax(0, 1fr)); gap:14px; align-items:stretch; }
    @media (max-width: 1100px) { .cols { grid-template-columns:1fr 1fr; } .cols > :nth-child(3) { grid-column:1 / -1; } }
    @media (max-width: 760px) { .cols { grid-template-columns:1fr; } }
    .card { background:#fff; border:1px solid var(--line); border-radius:16px; padding:14px 16px; box-shadow:0 4px 16px rgba(40,30,80,.05); min-width:0; }
    .card--from { background:linear-gradient(#fff4f6,#fdeef1); border-color:#f3c1cb; }
    .card__head { display:flex; align-items:center; justify-content:space-between; margin-bottom:10px; }
    .card__head h2 { margin:0; font-size:18px; font-weight:700; display:flex; align-items:center; gap:8px; }
    .num { width:24px; height:24px; border-radius:50%; background:var(--rose); color:#fff; display:grid; place-items:center; font:700 13px 'Outfit',sans-serif; }
    .muted { color:var(--sub); font-size:12px; margin:0; font-family:'Inter',sans-serif; font-weight:400; }
    .err { color:#b3261e; font-size:13px; margin:0; }
    .note { color:var(--warning); background:var(--warning-bg); font-size:13px; padding:6px 10px; border-radius:6px; margin:6px 0 0; }
    .hint { font-size:11px; color:var(--sub); }
    .fld { display:flex; flex-direction:column; gap:3px; margin-bottom:9px; min-width:0; }
    .fld__l { font:500 12px 'Inter',sans-serif; color:var(--sub); }
    .fld__l b { color:#b3261e; }
    .row { display:flex; align-items:center; gap:6px; }
    .row--top { align-items:flex-start; }
    .grow { flex:1; min-width:0; }
    .pair { display:grid; grid-template-columns:1fr 1fr; gap:0 10px; }
    .in { height:34px; padding:0 10px; border:1px solid var(--line); border-radius:10px; background:#fff;
          font:400 14px 'Inter',sans-serif; color:var(--ink); outline:none; width:100%; box-sizing:border-box; }
    .in:focus { border-color:var(--rose); box-shadow:0 0 0 3px rgba(200,48,75,.15); }
    .in--area { height:52px; padding:7px 10px; resize:vertical; }
    .pick { position:relative; }
    .pick__list { position:absolute; z-index:20; top:38px; left:0; right:0; margin:0; padding:4px; list-style:none; background:#fff;
                  border:1px solid var(--line); border-radius:12px; box-shadow:0 10px 30px rgba(40,30,80,.15); max-height:260px; overflow:auto; }
    .pick__list li { padding:8px 10px; border-radius:8px; cursor:pointer; font:400 14px 'Inter',sans-serif; }
    .pick__list li:hover { background:#fdeef1; }
    .keep { font-size:12px; }
    .radio { display:flex; align-items:center; gap:6px; margin-right:12px; font:400 14px 'Inter',sans-serif; cursor:pointer; }
    .radio input { width:16px; height:16px; accent-color:var(--rose); }
    .icon-btn { flex-shrink:0; width:34px; height:34px; border-radius:10px; border:1px solid var(--line); background:#fff;
                       color:var(--sub); display:grid; place-items:center; cursor:pointer; }
    .icon-btn mat-icon { font-size:18px; width:18px; height:18px; }
    .icon-btn:hover { color:var(--rose); border-color:var(--rose); }
    .inv-row + .inv-row, .eway .row + .row, .inv-eway { margin-top:6px; }
    .inv-err { margin:4px 0 0; }
    .in--bad { border-color:#b3261e; }
    .bar { margin-top:14px; background:#fff; border:1px solid var(--line); border-radius:16px; padding:10px 16px;
           display:flex; align-items:center; gap:14px; flex-wrap:wrap; box-shadow:0 4px 16px rgba(40,30,80,.05); }
    .bar__l { white-space:nowrap; }
    .bar__svc { flex:1; min-width:240px; }
    .svc { display:flex; flex-wrap:wrap; gap:8px; }
    .svc__b { display:flex; flex-direction:column; align-items:flex-start; gap:1px; padding:6px 12px; min-width:120px; border-radius:10px;
              border:1px solid var(--line); background:#fff; cursor:pointer; font-family:inherit; text-align:left; }
    .svc__b:disabled { opacity:.5; cursor:not-allowed; }
    .svc__b--on { border-color:var(--rose); box-shadow:0 0 0 1px var(--rose) inset; background:#fff4f6; }
    .svc__n { font-weight:600; font-size:14px; }
    .svc__p { color:var(--sub); font:500 12px 'Inter',sans-serif; }
    .total { text-align:right; line-height:1.15; }
    .total small { display:block; font:400 12px 'Inter',sans-serif; color:var(--sub); }
    .total b { font:700 22px 'Outfit',sans-serif; color:var(--rose-d); }
    .bar__btns { display:flex; gap:8px; flex-wrap:wrap; }
    .book { display:inline-flex; align-items:center; gap:6px; height:42px; padding:0 22px; border:0; border-radius:12px; cursor:pointer;
            color:#fff; font:700 16px 'Outfit',sans-serif; background:linear-gradient(#d23a55,#a3223a); box-shadow:0 4px 12px rgba(163,34,58,.3); }
    .book:disabled { opacity:.6; cursor:wait; }
    .book--plain { background:#fff; color:#a3223a; border:2px solid #d23a55; box-shadow:none; }
    .keys { margin-top:6px; }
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
    quickGstReason(this.ewayRequired(), this.invoices(), Number(this.declared()) || null, this.eway(), this.ewayThreshold()));
  protected readonly serviceId = signal<string | null>(null);
  /** Only a hub may book at the customer's premises, so only a hub sees "Booked at". */
  protected readonly hubBooking = signal(false);
  protected readonly bookedAt = signal<BookedAt>('HUB');
  protected readonly bookedAtOptions = BOOKED_AT_OPTIONS;
  /** The booking branch (own, or "Book as branch / hub"). */
  protected readonly bookingBranchId = computed(() => this.acting.effectiveId());
  /** Hub "Book on behalf of": kept for the next parcel, like the From side. */
  protected readonly onBehalfOf = signal<string | null>(null);
  /** The branch whose rates price the parcel: the on-behalf branch, else the booking branch. */
  private get pricingBranchId(): string | null { return this.hubBooking() && this.onBehalfOf() ? this.onBehalfOf() : this.myBranchId; }
  private onBehalfBody(): { onBehalfOfBranchId: string } | Record<string, never> {
    const id = this.hubBooking() ? this.onBehalfOf() : null;
    return id ? { onBehalfOfBranchId: id } : {};
  }
  protected onBehalfChanged(id: string | null): void {
    if (id === this.onBehalfOf()) return;
    this.onBehalfOf.set(id);
    this.scheduleRates();
  }

  // ---- derived / remote ----
  protected readonly areaMsg = signal<string | null>(null);
  private areaId: string | null = null;
  protected readonly rates = signal<ServiceRate[]>([]);
  protected readonly ratesLoading = signal(false);
  protected readonly ratesError = signal<string | null>(null);
  /** The chosen service's price, GST included, shown beside the Book buttons. */
  protected readonly usable = rateUsable;
  protected readonly rateNotSetNote = RATE_NOT_SET_NOTE;
  protected readonly rateNotSetLabel = RATE_NOT_SET_LABEL;
  protected readonly anyRateNotSet = computed(() => this.rates().some((r) => r.rateNotSet));
  protected readonly selectedNet = computed(() => this.rates().find((r) => r.id === this.serviceId())?.net ?? null);
  protected readonly submitting = signal(false);
  private freightCalc: FreightCalculationResponse | null = null;

  private serviceTypes: SelectOption[] = [];
  private paymentModes: SelectOption[] = [];
  private gstPct = 18;
  private minWeightKg: number | null = null;
  /** The picked client's own minimum chargeable weight; replaces the company default when set. */
  private clientMinWeightKg: number | null = null;
  private toPayCharge = 0;
  private roundOffRule = 'NEAREST_ONE';

  private readonly rateTrigger$ = new Subject<void>();
  private readonly areaTrigger$ = new Subject<string>();

  protected readonly clientMatches = computed(() => {
    const q = this.clientText().trim().toLowerCase();
    const all = this.clientOptions();
    return (q && !this.clientId() ? all.filter((o) => o.label.toLowerCase().includes(q)) : all).slice(0, 10);
  });

  /** Typed in kg, as the engine works. */
  private weightKg(): number { return Number(this.weight()) || 0; }
  private chargeableKg(): number {
    const w = this.weightKg();
    const min = this.clientMinWeightKg ?? this.minWeightKg;
    return min == null ? w : Math.max(w, min);
  }

  protected readyForRates(): boolean {
    return !!(this.clientId() && /^\d{6}$/.test(this.receiverPincode()) && /^\d{6}$/.test(this.senderPincode())
      && (Number(this.pieces()) || 0) > 0 && this.weightKg() > 0);
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Instant Booking' }]);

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
      if (!out.rates.some((r) => r.id === cur && rateUsable(r))) {
        this.serviceId.set(out.rates.find((r) => rateUsable(r))?.id ?? null);
      }
    });
  }

  private loadBranchContext(force: boolean): void {
    const id = this.myBranchId;
    this.hubBooking.set(false);
    if (force) this.onBehalfOf.set(null);
    this.masters.branchDirectory().subscribe((list) => {
      const mine = list.find((b) => b.id === id);
      this.hubBooking.set(mine?.branchType === 'HUB');
      if (!this.hubBooking()) this.bookedAt.set('HUB');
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

  /** Kilograms to the gram: up to 5 digits and 3 decimals. Anything else leaves the box as it was. */
  protected onWeight(e: Event): void {
    const el = e.target as HTMLInputElement;
    if (/^\d{0,5}(\.\d{0,3})?$/.test(el.value)) this.weight.set(el.value);
    else el.value = this.weight();
    this.scheduleRates();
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
    if (this.clientId()) { this.clientId.set(''); this.clientMinWeightKg = null; this.scheduleRates(); }
  }
  protected closeClient(): void { setTimeout(() => this.clientOpen.set(false), 150); }

  protected pickClient(id: string): void {
    const opt = this.clientOptions().find((o) => o.value === id);
    if (!opt) return;
    // The GSTIN belongs to the client: never carry the last one's over, even if this one fails to load.
    if (id !== this.clientId()) { this.setEway('consignorGstin', ''); this.clientMinWeightKg = null; }
    this.clientText.set(opt.label);
    this.clientId.set(id);
    this.clientOpen.set(false);
    this.customers.get(id).subscribe({
      next: (c: CustomerResponse) => {
        if (this.clientId() !== id) return; // another client was picked meanwhile
        this.consignor.set(c.displayName);
        this.consignorMobile = c.mobile;
        this.clientMinWeightKg = c.minChargeableWeightKg != null ? Number(c.minChargeableWeightKg) : null;
        // The credit client is the consignor: its GSTIN goes on the E-Way Bill unless one is typed.
        if (c.gstNumber && !this.eway().consignorGstin.trim()) this.setEway('consignorGstin', c.gstNumber);
        const from = consignorFromCustomer(c);
        this.consignorAddress.set(from.address);
        this.pincodeOf(from).subscribe((code) => {
          if (this.clientId() !== id) return;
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
  /** Each invoice over the E-Way Bill limit needs its own E-Way Bill No (owner, 2027-01-02). */
  protected invoiceEwayRequired(l: InvoiceLine): boolean { return invoiceEwayRequired(l, this.ewayThreshold()); }
  protected invoiceEwayError(l: InvoiceLine): string | null { return invoiceEwayError(l); }
  /** Digits only, at most 14 (an E-Way Bill No). */
  protected ewayDigits(e: Event): string {
    const el = e.target as HTMLInputElement;
    const v = el.value.replace(/\D/g, '').slice(0, 14);
    if (el.value !== v) el.value = v;
    return v;
  }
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
    const tbb = isTbbLabel(this.paymentModes.find((o) => o.value === payId)?.label);

    const freight$ = this.freight.calculate({
      bookingBranchId: this.pricingBranchId as string, destinationPincode: this.receiverPincode(), destinationAreaId: this.areaId,
      chargeableWeight: chargeable, businessCustomerId: this.clientId() || null, declaredValue: declared,
      numberOfPackages: pieces
    });

    return freight$.pipe(
      switchMap((f) => {
        this.freightCalc = f;
        return forkJoin(this.serviceTypes.map((s) =>
          this.service.preview({
            bookingBranchId: this.myBranchId as string, ...this.onBehalfBody(),
            pickupPincode: this.senderPincode(), deliveryPincode: this.receiverPincode(),
            serviceTypeId: s.value, paymentModeId: payId, actualWeight: chargeable, totalActualWeight: this.weightKg(),
            declaredValue: declared, numberOfPackages: pieces, businessCustomerId: this.clientId() || null
          }).pipe(
            map((p): ServiceRate => rateNotSetState(tbb, p, f) === 'note'
              ? { id: s.value, label: s.label, net: null, error: null, rateNotSet: true }
              : rateNotSetState(tbb, p, f) === 'blocked'
              ? { id: s.value, label: s.label, net: null, error: RATE_NOT_SET_BLOCKED }
              : rateHidden(p, f)
              ? { id: s.value, label: s.label, net: null, error: null, hidden: true }
              : { id: s.value, label: s.label, net: this.estimate(p, f, toPay), error: null }),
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
      // The first empty field: the client on a fresh screen, the consignee after a booking.
      (fields.find((f) => !f.value.trim()) ?? fields[0])?.focus();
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
    const body: CreateShipmentRequest = {
      bookingBranchId: this.myBranchId,
      manualShipmentNumber: this.shipmentNo().trim() || null,
      pickupPincode: this.senderPincode(), deliveryPincode: this.receiverPincode(),
      senderName: this.consignor().trim(), senderAddress: this.consignorAddress().trim() || this.consignor().trim(),
      senderContact: this.consignorMobile || this.phone(),
      receiverName: this.consignee().trim(), receiverAddress: this.address().trim(), receiverContact: this.phone(),
      serviceTypeId: this.serviceId() as string, paymentModeId: this.paymentModeId,
      shipmentType: 'NON_DOCUMENT', // Instant Booking books parcels only
      declaredValue: declared, invoiceValue: declared, numberOfPackages: pieces,
      items: [{ itemName: 'Parcel', quantity: pieces, weight: this.weightKg(), declaredValue: declared,
        hsnCode: this.eway().hsnCode.trim() || null, quantityUnit: this.eway().hsnCode.trim() ? 'NOS' : null }],
      gst: quickGstBlock(this.invoices(), this.eway()),
      ewayBill: quickEwayBillBlock(this.ewayRequired(), this.invoices(), this.eway()),
      destinationAreaId: this.areaId, businessCustomerId: this.clientId(),
      invoiceNumber: invoiceText,
      deliveryType: 'DOOR',
      ...(this.hubBooking() ? { bookedAt: this.bookedAt() } : {}),
      ...this.onBehalfBody()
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

  /** Clears the To and Parcel columns for the next parcel; the From column stays. */
  private resetParcel(): void {
    this.shipmentNo.set('');
    this.pieces.set('1');
    this.weight.set('');
    this.consignee.set('');
    this.receiverPincode.set(''); this.areaId = null; this.areaMsg.set(null);
    this.address.set('');
    this.phone.set('');
    this.declared.set('');
    this.invoices.set([{ no: '', value: '' }]);
    this.serviceId.set(null);
    // The consignor's GSTIN stays with the client; everything else on the E-Way Bill is per parcel.
    this.eway.set({ ...emptyEway(), consignorGstin: this.eway().consignorGstin });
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
