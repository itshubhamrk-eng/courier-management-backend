import { ChangeDetectionStrategy, Component, DestroyRef, HostListener, computed, effect, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { Observable, catchError, concatMap, from, map, of } from 'rxjs';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { NotificationService } from '@core/services/notification.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { CustomerService } from '@features/customer/customer.service';
import { ShipmentPrintDataService } from '../shipment-print-data.service';
import { printShipmentCopies } from '../shipment-copy-print.util';
import { BulkBookingService } from './bulk-booking.service';
import { BULK_COLUMNS, BulkGridRow, BulkMode, BulkRowCheck, BulkRowResult } from './bulk-booking.model';
import { applyChecks, applyResults, bookableRows, cellError, chunk, editCell, markUnknown, summary, toGridRows } from './bulk-booking.util';

type Filter = 'ALL' | 'ERROR' | 'READY' | 'BOOKED';
type Batch = { branchId: string; customerId: string | null };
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
  imports: [ActAsBranch, UiAutocomplete, ReactiveFormsModule, MatIconModule, DecimalPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="bb-top">
      <app-act-as-branch label="Book as branch / hub" />
      <a routerLink="/shipments/quick" class="bb-link">Quick Booking</a>
    </div>

    <section class="card">
      <header class="card__head"><h2><mat-icon>upload_file</mat-icon> Bulk Booking</h2></header>
      <div class="bb-setup">
        <div class="bb-modes" role="radiogroup" aria-label="Booking type">
          <button type="button" class="chip" [class.on]="mode() === 'TBB'" [disabled]="locked()" (click)="setMode('TBB')">TBB customer</button>
          <button type="button" class="chip" [class.on]="mode() === 'CASH'" [disabled]="locked()" (click)="setMode('CASH')">Normal (cash)</button>
        </div>
        @if (mode() === 'TBB') {
          <div class="bb-customer">
            <app-autocomplete label="TBB Customer" [control]="customerCtrl" [options]="customerOptions()" placeholder="Type a customer name…" />
          </div>
        }
        <button type="button" class="btn" (click)="downloadTemplate()"><mat-icon>download</mat-icon> Download template</button>
        <label class="btn btn--primary" [class.disabled]="!canUpload()">
          <mat-icon>upload</mat-icon> Upload Excel
          <input type="file" accept=".xlsx" hidden [disabled]="!canUpload()" (change)="onFile($event)" />
        </label>
        @if (rows().length) {
          <button type="button" class="btn" [disabled]="booking()" (click)="clear()">Clear table</button>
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
          <div class="bb-filters">
            <button type="button" class="chip" [class.on]="filter() === 'ALL'" (click)="filter.set('ALL')">All {{ stats().total }}</button>
            <button type="button" class="chip" [class.on]="filter() === 'ERROR'" (click)="filter.set('ERROR')">Errors {{ stats().errors + stats().failed + stats().unknown }}</button>
            <button type="button" class="chip" [class.on]="filter() === 'READY'" (click)="filter.set('READY')">Ready {{ stats().ready }}</button>
            <button type="button" class="chip" [class.on]="filter() === 'BOOKED'" (click)="filter.set('BOOKED')">Booked {{ stats().booked }}</button>
          </div>
          <span class="bb-total">Ready freight ₹{{ stats().readyFreight | number: '1.2-2' }}</span>
          @if (stats().failed) {
            <button type="button" class="btn" [disabled]="booking()" (click)="recheckFailed()">Check failed rows again</button>
          }
          @if (stats().booked) {
            <button type="button" class="btn" (click)="printBooked()"><mat-icon>print</mat-icon> Print booked</button>
          }
          <button type="button" class="btn btn--primary" data-test="book" [disabled]="!canBook()" (click)="book()">{{ bookLabel() }}</button>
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
  `,
  styles: [`
    :host { display: block; padding: 12px; }
    .bb-top { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
    .card { background: var(--surface, #fff); border: 1px solid var(--border, #e2e8f0); border-radius: 8px; padding: 12px; margin-bottom: 12px; }
    .card__head h2 { display: flex; align-items: center; gap: 6px; font-size: 16px; margin: 0 0 10px; }
    .bb-setup, .bb-bar, .bb-filters, .bb-modes { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
    .bb-bar { margin-bottom: 8px; }
    .bb-filters { margin-right: auto; }
    .bb-customer { min-width: 280px; }
    .chip { border: 1px solid var(--border, #cbd5e1); background: transparent; border-radius: 16px; padding: 4px 12px; cursor: pointer; }
    .chip.on { background: var(--primary, #2563eb); color: #fff; border-color: transparent; }
    .btn { display: inline-flex; align-items: center; gap: 4px; border: 1px solid var(--border, #cbd5e1); background: transparent; border-radius: 6px; padding: 6px 12px; cursor: pointer; }
    .btn--primary { background: var(--primary, #2563eb); color: #fff; border-color: transparent; }
    .btn:disabled, .btn.disabled { opacity: .5; cursor: not-allowed; }
    .bb-hint { color: var(--muted, #64748b); margin: 8px 0 0; }
    .bb-file-error { color: var(--danger, #dc2626); display: flex; align-items: center; gap: 4px; margin: 8px 0 0; }
    .bb-scroll { overflow: auto; max-height: 65vh; }
    .bb-table { border-collapse: collapse; font-size: 13px; }
    .bb-table th { position: sticky; top: 0; background: var(--surface-2, #f1f5f9); text-align: left; padding: 4px 6px; white-space: nowrap; }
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
  /** Branch and customer the rows were checked for, fixed at upload: every check and booking uses these. */
  private readonly batch = signal<Batch | null>(null);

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
  }

  setMode(mode: BulkMode): void {
    if (this.locked()) return;
    this.mode.set(mode);
    this.fileErrors.set([]);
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
      error: () => this.notify.error('The template could not be downloaded.'),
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
        this.batch.set({ branchId, customerId });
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
    const done = () => { this.rows.set([]); this.batch.set(null); this.fileErrors.set([]); this.filter.set('ALL'); };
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
    from(chunk(ready, CHUNK)).pipe(
      concatMap((part) => this.service.book(this.request(batch, part)).pipe(
        map((results): BookOutcome => ({ results })),
        // No answer: the server may have booked some of these rows. They stay locked.
        catchError(() => of<BookOutcome>({ unknown: part.map((r) => r.rowNo) })))),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: (outcome) => {
        if (outcome.unknown) {
          this.rows.update((rows) => markUnknown(rows, outcome.unknown!, NO_ANSWER));
          return;
        }
        const results: BulkRowResult[] = outcome.results ?? [];
        booked += results.filter((r) => r.shipmentNumber).length;
        this.rows.update((rows) => applyResults(rows, results));
      },
      complete: () => {
        this.booking.set(false);
        const msg = `Booked ${booked} of ${ready.length} rows.`;
        if (booked === ready.length) this.notify.success(msg); else this.notify.error(msg);
      },
    });
  }

  printBooked(): void {
    const ids = this.rows().filter((r) => r.status === 'BOOKED' && r.shipmentId).map((r) => r.shipmentId as string);
    if (!ids.length) return;
    this.printData.buildMany(ids).subscribe({
      next: (list) => printShipmentCopies(list),
      error: () => this.notify.error('The prints could not be prepared.'),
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
