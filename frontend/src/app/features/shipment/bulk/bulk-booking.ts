import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, HostListener, computed, effect, inject, signal, untracked } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { Observable, catchError, concatMap, from, map, of } from 'rxjs';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { BookOnBehalf } from '@shared/components/book-on-behalf/book-on-behalf';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { CustomerService } from '@features/customer/customer.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { BookedAt } from '@core/utils/booked-at.util';
import { ShipmentPrintDataService } from '../shipment-print-data.service';
import { printShipmentCopies } from '../shipment-copy-print.util';
import { BulkBookingService } from './bulk-booking.service';
import { BULK_COLUMNS, BulkGridRow, BulkMode, BulkRowCheck, BulkRowResult } from './bulk-booking.model';
import { applyChecks, applyResults, bookableRows, cellError, chunk, editCell, markUnknown, summary, toGridRows } from './bulk-booking.util';
import { reasonOf, withReason } from '@shared/utils/error-reason.util';

type Filter = 'ALL' | 'ERROR' | 'READY' | 'BOOKED';
type Batch = { branchId: string; customerId: string | null; bookedAt: BookedAt; onBehalfOfBranchId: string | null };
/** A book call either answered with per-row results, or got no answer for these rows. */
type BookOutcome = { results?: BulkRowResult[]; unknown?: number[] };

const NO_ANSWER = 'No answer from the server: this row may already be booked. Check Shipment Search before booking it again.';

/** Rows per server call — the server books at most 50 at a time. */
const CHUNK = 50;
/** Quiet time after typing in a row before that row is checked again. */
const RECHECK_MS = 400;

/**
 * Bulk Booking: upload an Excel file of shipments, fix problems in the table, then book
 * every ready row. Each row is checked and booked on its own by the server, through the
 * same code as a single booking.
 */
@Component({
  selector: 'app-bulk-booking',
  standalone: true,
  imports: [ActAsBranch, UiAutocomplete, ReactiveFormsModule, MatIconModule, DecimalPipe, RouterLink, BookOnBehalf],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="page">
    <header class="page__head">
      <div><h1 class="text-h1">Bulk Booking</h1><p class="text-caption">Book many shipments at once from an Excel sheet.</p></div>
      <div class="page__actions"><app-act-as-branch label="Book as branch / hub" /><a routerLink="/shipments/quick" class="bb-link">Instant Booking</a></div>
    </header>

    <section class="card">
      <div class="bb-pick">
        <div class="bb-step">
          <span class="bb-step__label">1 · Booking type</span>
          <div class="bb-seg" role="radiogroup" aria-label="Booking type">
            <button type="button" role="radio" class="bb-seg__opt" [class.on]="mode() === 'TBB'" [attr.aria-checked]="mode() === 'TBB'"
                    [disabled]="locked()" (click)="setMode('TBB')"><mat-icon aria-hidden="true">apartment</mat-icon>TBB customer</button>
            <button type="button" role="radio" class="bb-seg__opt" [class.on]="mode() === 'CASH'" [attr.aria-checked]="mode() === 'CASH'"
                    [disabled]="locked()" (click)="setMode('CASH')"><mat-icon aria-hidden="true">payments</mat-icon>Normal (cash)</button>
          </div>
        </div>
        @if (hubBranch()) {
          <div class="bb-step" data-test="booked-at">
            <span class="bb-step__label">{{ steps().bookedAt }} · Booked at</span>
            <div class="bb-seg" role="radiogroup" aria-label="Booked at">
              <button type="button" role="radio" class="bb-seg__opt" [class.on]="bookedAt() === 'HUB'" [attr.aria-checked]="bookedAt() === 'HUB'"
                      [disabled]="locked()" (click)="setBookedAt('HUB')"><mat-icon aria-hidden="true">warehouse</mat-icon>Hub</button>
              <button type="button" role="radio" class="bb-seg__opt" [class.on]="bookedAt() === 'CUSTOMER'" [attr.aria-checked]="bookedAt() === 'CUSTOMER'"
                      [disabled]="locked()" (click)="setBookedAt('CUSTOMER')"><mat-icon aria-hidden="true">storefront</mat-icon>At customer</button>
            </div>
          </div>
          <div class="bb-step bb-step--grow" data-test="on-behalf">
            <app-book-on-behalf [hubId]="bookingBranchId()" [locked]="locked()" [branchId]="onBehalfOf()" (branchIdChange)="setOnBehalf($event)" />
          </div>
        }
        @if (mode() === 'TBB') {
          <div class="bb-step bb-step--grow">
            <app-autocomplete [label]="steps().customer + ' · TBB customer'" [control]="customerCtrl" [options]="customerOptions()" placeholder="Type a customer name…" />
          </div>
        }
      </div>

      <div class="bb-file">
        <span class="bb-step__label">{{ steps().excel }} · Excel</span>
        <button type="button" class="bb-btn" (click)="downloadTemplate()"><mat-icon aria-hidden="true">download</mat-icon>Download template</button>
        <label class="bb-btn bb-btn--primary" [class.disabled]="!canUpload()">
          <mat-icon aria-hidden="true">upload</mat-icon>Upload Excel
          <input type="file" accept=".xlsx" hidden [disabled]="!canUpload()" (change)="onFile($event)" />
        </label>
        @if (rows().length && fileName()) {
          <span class="bb-file__info"><mat-icon aria-hidden="true">description</mat-icon><span data-test="file-info">{{ fileName() }} · {{ stats().total }} row{{ stats().total === 1 ? '' : 's' }}@if (batch()?.bookedAt === 'CUSTOMER') { · Booked at customer}</span></span>
        }
        @if (rows().length) {
          <button type="button" class="bb-btn bb-btn--danger bb-file__clear" data-test="clear" [disabled]="booking()" (click)="clear()"><mat-icon aria-hidden="true">delete</mat-icon>Clear table</button>
        }
      </div>
      @if (mode() === 'TBB' && !customerCtrl.value) {
        <p class="bb-hint">Pick the TBB customer first: every row is booked for that customer.</p>
      }
      @for (e of fileErrors(); track e) {
        <p class="bb-file-error"><mat-icon>error</mat-icon> {{ e }}</p>
      }
    </section>

    @if (rows().length) {
      <section class="card">
        <div class="bb-bar">
          <div class="bb-tabs" role="tablist" aria-label="Rows to show">
            <button type="button" role="tab" class="bb-tab" [class.on]="filter() === 'ALL'" [attr.aria-selected]="filter() === 'ALL'" (click)="filter.set('ALL')">All <span class="bb-count">{{ stats().total }}</span></button>
            <button type="button" role="tab" class="bb-tab" [class.on]="filter() === 'ERROR'" [attr.aria-selected]="filter() === 'ERROR'" (click)="filter.set('ERROR')">Errors <span class="bb-count bb-count--bad">{{ stats().errors + stats().failed + stats().unknown }}</span></button>
            <button type="button" role="tab" class="bb-tab" [class.on]="filter() === 'READY'" [attr.aria-selected]="filter() === 'READY'" (click)="filter.set('READY')">Ready <span class="bb-count bb-count--ok">{{ stats().ready }}</span></button>
            <button type="button" role="tab" class="bb-tab" [class.on]="filter() === 'BOOKED'" [attr.aria-selected]="filter() === 'BOOKED'" (click)="filter.set('BOOKED')">Booked <span class="bb-count">{{ stats().booked }}</span></button>
          </div>
          <div class="bb-act">
            @if (stats().failed) {
              <button type="button" class="bb-btn" [disabled]="booking()" (click)="recheckFailed()"><mat-icon aria-hidden="true">refresh</mat-icon>Check failed rows again</button>
            }
            @if (stats().booked) {
              <button type="button" class="bb-btn" (click)="printBooked()"><mat-icon aria-hidden="true">print</mat-icon>Print booked</button>
            }
            <span class="bb-total"><span class="bb-total__label">Ready freight</span> ₹{{ stats().readyFreight | number: '1.2-2' }}</span>
            <button type="button" class="bb-btn bb-btn--primary" data-test="book" [disabled]="!canBook()" (click)="book()"><mat-icon aria-hidden="true">check</mat-icon><span class="bb-btn__label">{{ bookLabel() }}</span></button>
          </div>
        </div>

        <div class="bb-scroll">
          <table class="bb-table">
            <thead>
              <tr>
                <th>Row</th>
                @for (c of columns(); track c.key) { <th>{{ c.header }}@if (c.required) {<span class="req">*</span>}</th> }
                <th>Freight</th>
                <th>Status</th>
                <th></th>
              </tr>
            </thead>
            <tbody>
              @for (r of visibleRows(); track r.rowNo) {
                <tr [attr.data-row]="r.rowNo" [class]="'st-' + r.status">
                  <td class="num">{{ r.rowNo }}</td>
                  @for (c of columns(); track c.key) {
                    <td>
                      <input [attr.data-key]="c.key" [value]="r.cells[c.key] ?? ''" [readOnly]="isLocked(r)"
                             [class.bad]="!!err(r, c.key)" [title]="err(r, c.key) ?? ''"
                             (input)="onCell(r.rowNo, c.key, $event)" />
                    </td>
                  }
                  <td class="num">{{ r.freight == null ? '' : (r.freight | number: '1.2-2') }}</td>
                  <td class="status">
                    @switch (r.status) {
                      @case ('BOOKED') { <span class="ok">{{ r.shipmentNumber }}</span> }
                      @case ('FAILED') { <span class="bad-text">Failed: {{ r.failure }}</span> }
                      @case ('UNKNOWN') { <span class="bad-text">{{ r.failure }}</span> }
                      @case ('CHECKING') { <span class="muted">Checking…</span> }
                      @case ('BOOKING') { <span class="muted">Booking…</span> }
                      @case ('READY') { <span class="ok">Ready</span> }
                      @default { <span class="bad-text">{{ rowErrors(r) }}</span> }
                    }
                  </td>
                  <td>
                    @if (!isLocked(r)) {
                      <button type="button" class="icon" aria-label="Delete row" (click)="remove(r.rowNo)"><mat-icon>delete</mat-icon></button>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>
    }
    </div>
  `,
  styles: [`
    :host { display: block; }
    .card { background: var(--surface, #fff); border: 1px solid var(--border, #e2e8f0); border-radius: 8px; padding: 12px; }
    .bb-pick { display: flex; flex-wrap: wrap; gap: 16px 24px; align-items: flex-end; }
    .bb-step { display: flex; flex-direction: column; gap: 6px; }
    .bb-step--grow { flex: 1 1 320px; min-width: 260px; }
    .bb-step__label { font-size: 12px; font-weight: 600; color: var(--content-muted, #64748b); white-space: nowrap; }
    .bb-seg { display: inline-flex; border: 1px solid var(--brand-600); border-radius: 8px; overflow: hidden; }
    .bb-seg__opt { display: inline-flex; align-items: center; gap: 6px; padding: 8px 16px; white-space: nowrap; border: 0; background: transparent; color: var(--brand-600); font: inherit; font-weight: 500; cursor: pointer; }
    .bb-seg__opt + .bb-seg__opt { border-left: 1px solid var(--brand-600); }
    .bb-seg__opt.on { background: var(--brand-600); color: var(--on-brand, #fff); }
    .bb-seg__opt:disabled { cursor: not-allowed; }
    .bb-seg__opt:disabled:not(.on) { opacity: .5; }
    .bb-seg__opt mat-icon, .bb-btn mat-icon, .bb-file__info mat-icon { font-size: 18px; width: 18px; height: 18px; }
    .bb-file { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 12px; margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--surface-border, #e2e8f0); }
    .bb-file__info { display: inline-flex; align-items: center; gap: 4px; color: var(--content-muted, #64748b); font-size: 13px; }
    .bb-file__clear { margin-left: auto; }
    .bb-btn { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--surface-border, #cbd5e1); background: transparent; color: var(--content-fg, inherit); border-radius: 8px; padding: 8px 14px; font: inherit; font-weight: 500; cursor: pointer; }
    .bb-btn:hover:not(:disabled):not(.disabled) { background: var(--surface-muted, #f1f5f9); }
    .bb-btn--primary { background: var(--brand-600); color: var(--on-brand, #fff); border-color: var(--brand-600); }
    .bb-btn--primary:hover:not(:disabled):not(.disabled) { background: var(--brand-700); }
    .bb-btn--danger { color: var(--danger, #dc2626); border-color: var(--danger, #dc2626); }
    .bb-btn--danger:hover:not(:disabled) { background: var(--danger-bg, #fef2f2); }
    .bb-btn:disabled, .bb-btn.disabled { opacity: .5; cursor: not-allowed; }
    .bb-bar { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 8px 16px; margin-bottom: 10px; border-bottom: 1px solid var(--surface-border, #e2e8f0); }
    .bb-tabs { display: flex; gap: 4px; margin-right: auto; }
    .bb-tab { display: inline-flex; align-items: center; gap: 8px; padding: 8px 14px; border: 0; border-bottom: 2px solid transparent; background: transparent; color: var(--content-fg, inherit); font: inherit; cursor: pointer; margin-bottom: -1px; }
    .bb-tab.on { border-bottom-color: var(--brand-600); color: var(--brand-600); font-weight: 600; }
    .bb-count { border-radius: 10px; padding: 0 8px; font-size: 12px; background: var(--surface-muted, #f1f5f9); color: var(--content-muted, #64748b); }
    .bb-count--bad { background: var(--danger-bg, #fef2f2); color: var(--danger, #dc2626); }
    .bb-count--ok { background: var(--success-bg, #f0fdf4); color: var(--success, #15803d); }
    .bb-act { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; padding-bottom: 8px; }
    .bb-total { font-weight: 700; white-space: nowrap; }
    .bb-total__label { font-weight: 400; color: var(--content-muted, #64748b); font-size: 13px; }
    .bb-hint { color: var(--muted, #64748b); margin: 8px 0 0; }
    .bb-file-error { color: var(--danger, #dc2626); display: flex; align-items: center; gap: 4px; margin: 8px 0 0; }
    .bb-scroll { overflow: auto; max-height: 65vh; }
    .bb-table { border-collapse: collapse; font-size: 13px; }
    .bb-table th { position: sticky; top: 0; background: var(--surface-muted, #f1f5f9); text-align: left; padding: 4px 6px; white-space: nowrap; }
    .bb-table td { padding: 2px 4px; border-top: 1px solid var(--border, #e2e8f0); }
    .bb-table input { width: 120px; padding: 3px 5px; border: 1px solid transparent; border-radius: 4px; background: transparent; }
    .bb-table input:focus { border-color: var(--primary, #2563eb); outline: none; }
    .bb-table input.bad { border-color: var(--danger, #dc2626); background: #fef2f2; }
    .bb-table input[readonly] { color: var(--muted, #64748b); }
    .st-BOOKED { background: #f0fdf4; }
    .num { text-align: right; white-space: nowrap; }
    .status { min-width: 180px; max-width: 320px; }
    .ok { color: #15803d; font-weight: 600; }
    .bad-text { color: var(--danger, #dc2626); }
    .muted { color: var(--muted, #64748b); }
    .req { color: var(--danger, #dc2626); }
    .icon { border: 0; background: transparent; cursor: pointer; color: var(--muted, #64748b); }
  `],
})
export class BulkBooking {
  private readonly service = inject(BulkBookingService);
  private readonly customers = inject(CustomerService);
  private readonly acting = inject(ActingBranchService);
  private readonly notify = inject(NotificationService);
  private readonly dialog = inject(DialogService);
  private readonly printData = inject(ShipmentPrintDataService);
  private readonly masters = inject(MasterDataService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly timers = new Map<number, ReturnType<typeof setTimeout>>();

  readonly mode = signal<BulkMode>('CASH');
  readonly customerCtrl = new FormControl<string | null>(null);
  private readonly customerId = toSignal(this.customerCtrl.valueChanges, { initialValue: null });
  readonly customerOptions = signal<SelectOption[]>([]);
  readonly rows = signal<BulkGridRow[]>([]);
  readonly fileErrors = signal<string[]>([]);
  readonly filter = signal<Filter>('ALL');
  readonly booking = signal(false);
  /** Name of the uploaded Excel file, shown beside Upload. */
  readonly fileName = signal<string | null>(null);
  /** Branch and customer the rows were checked for, fixed at upload: every check and booking uses these. */
  protected readonly batch = signal<Batch | null>(null);
  /** Booked at picked for the whole file; only offered when the booking branch is a hub. */
  readonly bookedAt = signal<BookedAt>('HUB');
  /** Hub "Book on behalf of" for the whole file: one choice per upload, fixed in the batch. */
  readonly onBehalfOf = signal<string | null>(null);
  protected readonly bookingBranchId = computed(() => this.acting.effectiveId());
  private readonly branches = toSignal(this.masters.branchDirectory().pipe(catchError(() => of([]))), { initialValue: [] });
  /** Booked at Customer is for hub bookings only (the server refuses it elsewhere). */
  readonly hubBranch = computed(() => {
    const id = this.acting.effectiveId();
    return !!id && this.branches().some((b) => b.id === id && b.branchType === 'HUB');
  });
  /** Step numbers: Booking type, Booked at (hubs only), TBB customer (TBB only), Excel. */
  readonly steps = computed(() => {
    const bookedAt = this.hubBranch() ? 2 : 0;
    const customer = (bookedAt || 1) + 1;
    return { bookedAt, customer, excel: this.mode() === 'TBB' ? customer + 1 : customer };
  });

  readonly columns = computed(() => BULK_COLUMNS[this.mode()]);
  readonly stats = computed(() => summary(this.rows()));
  /** Mode and customer stay fixed while the table holds rows: every row was checked against them. */
  readonly locked = computed(() => this.rows().length > 0);
  readonly canUpload = computed(() => !this.locked() && (this.mode() === 'CASH' || !!this.customerId()));
  readonly canBook = computed(() => !this.booking() && this.stats().ready > 0
    && !this.rows().some((r) => r.status === 'CHECKING' || r.status === 'BOOKING'));
  readonly bookLabel = computed(() => {
    const n = this.stats().ready;
    return `Book ${n} ready row${n === 1 ? '' : 's'}`;
  });
  readonly visibleRows = computed(() => {
    const f = this.filter();
    return this.rows().filter((r) => f === 'ALL'
      || (f === 'ERROR' && (r.status === 'ERROR' || r.status === 'FAILED' || r.status === 'UNKNOWN'))
      || (f === 'READY' && r.status === 'READY')
      || (f === 'BOOKED' && r.status === 'BOOKED'));
  });

  constructor() {
    this.customers.businessCustomers().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (list) => this.customerOptions.set(list.map((c) => ({ value: c.id, label: `${c.displayName} (${c.customerCode})` }))),
    });
    this.destroyRef.onDestroy(() => this.timers.forEach((t) => clearTimeout(t)));
    effect(() => {
      if (this.locked()) this.customerCtrl.disable({ emitEvent: false });
      else this.customerCtrl.enable({ emitEvent: false });
    });
    // A "Book on behalf of" pick belongs to the hub it was made at: clear it when the acting branch
    // changes (not on the first run). A batch already uploaded keeps its own copy.
    let firstActingRun = true;
    effect(() => {
      this.acting.effectiveId();
      if (firstActingRun) { firstActingRun = false; return; }
      untracked(() => this.onBehalfOf.set(null));
    });
  }

  setMode(mode: BulkMode): void {
    if (this.locked()) return;
    this.mode.set(mode);
    this.fileErrors.set([]);
  }

  setBookedAt(value: BookedAt): void {
    if (this.locked()) return;
    this.bookedAt.set(value);
  }

  setOnBehalf(id: string | null): void {
    if (this.locked()) return;
    this.onBehalfOf.set(id);
  }

  err(row: BulkGridRow, key: string): string | null {
    return cellError(row, key);
  }

  rowErrors(row: BulkGridRow): string {
    return row.errors.map((e) => e.message).join(' ');
  }

  isLocked(row: BulkGridRow): boolean {
    return row.status === 'BOOKED' || row.status === 'BOOKING' || row.status === 'UNKNOWN';
  }

  downloadTemplate(): void {
    const mode = this.mode();
    this.service.template(mode).subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = `bulk-booking-${mode.toLowerCase()}.xlsx`;
        a.click();
        URL.revokeObjectURL(url);
      },
      error: (err: unknown) => this.notify.error(withReason('The template could not be downloaded.', err)),
    });
  }

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (file) this.upload(file);
  }

  upload(file: File): void {
    if (!this.canUpload()) return;
    const branchId = this.branchId();
    if (!branchId) return;
    const customerId = this.mode() === 'TBB' ? this.customerId() : null;
    this.fileErrors.set([]);
    this.service.parse(file, this.mode()).subscribe({
      next: (res) => {
        this.fileErrors.set(res.fileErrors);
        if (res.fileErrors.length) return;
        if (!res.rows.length) { this.fileErrors.set(['The file has no rows to book.']); return; }
        this.filter.set('ALL');
        this.batch.set({ branchId, customerId, bookedAt: this.hubBranch() ? this.bookedAt() : 'HUB',
          onBehalfOfBranchId: this.hubBranch() ? this.onBehalfOf() : null });
        this.fileName.set(file.name);
        this.rows.set(toGridRows(res.rows));
        this.check(res.rows.map((r) => r.rowNo));
      },
      error: (e) => this.fileErrors.set([e?.error?.message ?? 'The file could not be read.']),
    });
  }

  onCell(rowNo: number, key: string, event: Event): void {
    const value = (event.target as HTMLInputElement).value;
    const before = this.rows();
    const after = editCell(before, rowNo, key, value);
    if (after === before) return;
    this.rows.set(after);
    clearTimeout(this.timers.get(rowNo));
    this.timers.set(rowNo, setTimeout(() => { this.timers.delete(rowNo); this.check([rowNo]); }, RECHECK_MS));
  }

  remove(rowNo: number): void {
    this.rows.update((rows) => rows.filter((r) => r.rowNo !== rowNo || this.isLocked(r)));
  }

  recheckFailed(): void {
    const failed = this.rows().filter((r) => r.status === 'FAILED').map((r) => r.rowNo);
    this.rows.update((rows) => rows.map((r) => r.status === 'FAILED' ? { ...r, status: 'CHECKING', failure: null } : r));
    this.check(failed);
  }

  clear(): void {
    const unbooked = this.rows().some((r) => r.status !== 'BOOKED');
    const done = () => { this.rows.set([]); this.batch.set(null); this.fileName.set(null); this.fileErrors.set([]); this.filter.set('ALL'); };
    if (!unbooked) { done(); return; }
    this.dialog.confirm({
      title: 'Clear the table',
      message: 'Rows that are not booked will be removed. Booked shipments stay booked.',
      confirmLabel: 'Clear',
    }).subscribe((ok) => { if (ok) done(); });
  }

  book(): void {
    if (!this.canBook()) return;
    const batch = this.batch();
    if (!batch) return;
    const ready = bookableRows(this.rows());
    const readyNos = new Set(ready.map((r) => r.rowNo));
    this.booking.set(true);
    this.rows.update((rows) => rows.map((r) => readyNos.has(r.rowNo) ? { ...r, status: 'BOOKING' } : r));
    let booked = 0;
    let firstReason: string | null = null;
    from(chunk(ready, CHUNK)).pipe(
      concatMap((part) => this.service.book(this.request(batch, part)).pipe(
        map((results): BookOutcome => ({ results })),
        // A refusal booked nothing, so the rows can be fixed and tried again. No answer: the
        // server may have booked some of these rows. They stay locked.
        catchError((err: HttpErrorResponse) => of<BookOutcome>(err.status >= 400 && err.status < 500 && err.status !== 408
          ? { results: part.map((r) => ({ rowNo: r.rowNo, shipmentId: null, shipmentNumber: null, error: reasonOf(err) })) }
          : { unknown: part.map((r) => r.rowNo) })))),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: (outcome) => {
        if (outcome.unknown) {
          firstReason ??= NO_ANSWER;
          this.rows.update((rows) => markUnknown(rows, outcome.unknown!, NO_ANSWER));
          return;
        }
        const results: BulkRowResult[] = outcome.results ?? [];
        firstReason ??= results.find((r) => r.error)?.error ?? null;
        booked += results.filter((r) => r.shipmentNumber).length;
        this.rows.update((rows) => applyResults(rows, results));
      },
      complete: () => {
        this.booking.set(false);
        const msg = `Booked ${booked} of ${ready.length} rows.`;
        if (booked === ready.length) this.notify.success(msg); else this.notify.error(firstReason ? `${msg} ${firstReason}` : msg);
      },
    });
  }

  printBooked(): void {
    const ids = this.rows().filter((r) => r.status === 'BOOKED' && r.shipmentId).map((r) => r.shipmentId as string);
    if (!ids.length) return;
    this.printData.buildMany(ids).subscribe({
      next: (list) => printShipmentCopies(list),
      error: (err: unknown) => this.notify.error(withReason('The prints could not be prepared.', err)),
    });
  }

  @HostListener('window:beforeunload', ['$event'])
  onLeave(event: BeforeUnloadEvent): void {
    if (this.rows().some((r) => r.status !== 'BOOKED')) {
      event.preventDefault();
      event.returnValue = '';
    }
  }

  /** Checks these rows, 50 per call, and puts the results on the table. */
  private check(rowNos: number[]): void {
    const batch = this.batch();
    if (!batch || !rowNos.length) return;
    const wanted = new Set(rowNos);
    const rows = this.rows().filter((r) => wanted.has(r.rowNo));
    from(chunk(rows, CHUNK)).pipe(
      concatMap((part) => this.validate(batch, part)),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe((checks) => this.rows.update((grid) => this.applyIfUnchanged(grid, checks, rows)));
  }

  private validate(batch: Batch, part: BulkGridRow[]): Observable<BulkRowCheck[]> {
    return this.service.validate(this.request(batch, part)).pipe(
      catchError((e) => of(part.map((r): BulkRowCheck => ({
        rowNo: r.rowNo, freight: null, netAmount: null, ewayBillRequired: false,
        errors: [{ column: null, message: e?.error?.message ?? 'This row could not be checked.' }],
      })))),
    );
  }

  /** A check is dropped when the row was edited again while it ran: a newer check is on its way. */
  private applyIfUnchanged(grid: BulkGridRow[], checks: BulkRowCheck[], sent: BulkGridRow[]): BulkGridRow[] {
    const sentCells = new Map(sent.map((r) => [r.rowNo, r.cells]));
    const current = new Map(grid.map((r) => [r.rowNo, r]));
    return applyChecks(grid, checks.filter((c) => {
      const row = current.get(c.rowNo);
      return row && row.cells === sentCells.get(c.rowNo) && row.status === 'CHECKING';
    }));
  }

  private request(batch: Batch, part: BulkGridRow[]) {
    return {
      mode: this.mode(),
      branchId: batch.branchId,
      customerId: batch.customerId,
      bookedAt: batch.bookedAt,
      ...(batch.onBehalfOfBranchId ? { onBehalfOfBranchId: batch.onBehalfOfBranchId } : {}),
      rows: part.map((r) => ({ rowNo: r.rowNo, cells: r.cells })),
    };
  }

  private branchId(): string | null {
    const id = this.acting.effectiveId();
    if (!id) {
      this.notify.error(this.acting.canAct() ? 'Pick a branch above to book for.' : 'No branch is assigned to your account.');
    }
    return id;
  }
}
