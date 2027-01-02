import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { exportReportXlsx, formatDateTime, words } from '@shared/utils/report-export.util';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ALL_ROWS, Page, PageQuery, emptyPage } from '@core/models/page.model';
import { TableColumn, UiTable } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { MasterDataService } from '@features/masters/master-data.service';
import { EwayBillActionsService } from '@features/shipment/eway-bill-actions.service';
import { EwayBillService } from '@features/shipment/eway-bill.service';
import { EWAY_BILL_ACTION_LABELS, EwayBillAction, EwayBillMonitorRow, MONITOR_VIEWS, MonitorView, actionsFor, nextTryText, validityText } from './eway-bill-monitor.util';
import { withReason } from '@shared/utils/error-reason.util';

/**
 * E-Way Bill Monitor: bills that need a person, grouped by what is wrong. A branch user sees
 * only shipments booked at or delivered by their own branch; admins pick a branch or see all.
 */
@Component({
  selector: 'app-eway-bill-monitor',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, UiTable, UiPagination, UiButton],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">E-Way Bill Monitor</h1>
          <p class="text-caption">Bills that need attention {{ myBranchId ? 'at your branch' : 'across the company' }}.</p></div>
        <div class="page__actions">
          @if (!myBranchId) {
            <label class="dfld">Branch
              <select (change)="onBranch($event)">
                <option value="">All branches</option>
                @for (b of branchOptions(); track b.value) { <option [value]="b.value">{{ b.label }}</option> }
              </select>
            </label>
          }
          <app-button variant="stroked" icon="download" [loading]="exporting()" (pressed)="exportExcel()">Export Excel</app-button>
        </div>
      </header>

      @if (blockedReason(); as reason) {
        <p class="blocked" role="alert">No E-Way Bills are being made: the GSP refused the login ({{ reason }}). An administrator must correct the account in Settings.</p>
      }

      <nav class="tabs" aria-label="E-Way Bill lists">
        @for (v of views; track v.value) {
          <button type="button" class="tab" [class.tab--on]="view() === v.value" [attr.aria-pressed]="view() === v.value" (click)="open(v.value)">
            {{ v.label }} <span class="tab__n">{{ counts()[v.value] ?? 0 }}</span>
          </button>
        }
      </nav>

      <app-table [columns]="columns" [rows]="page().content" [loading]="loading()" idKey="billId"
                 [startIndex]="page().page * page().size" emptyTitle="Nothing here" [emptyHint]="emptyHint()">
        <ng-template #row let-r>
          <td><a class="mono" [routerLink]="['/shipments', r.shipmentId]">{{ r.shipmentNumber }}</a><span class="sub">{{ words(r.shipmentStatus) }}</span></td>
          <td>{{ r.consignorName || '—' }}<span class="sub">{{ branchLabel(r.bookingBranchId) }}</span></td>
          <td><span class="mono">{{ r.ewayBillNumber || '—' }}</span>@if (r.testBill) { <span class="tag">TEST</span> }</td>
          <td><span class="chip" [class.chip--bad]="r.status === 'FAILED' || r.status === 'EXPIRED'" [class.chip--ok]="r.status === 'GENERATED'">{{ words(r.status) }}</span></td>
          <td>{{ validity(r) }}@if (r.nextRetryAt && r.status === 'FAILED') { <span class="sub">{{ nextTry(r.nextRetryAt) }}</span> }</td>
          <td class="why">{{ r.lastError || '—' }}</td>
          <td>
            @if (mayAct) {
              <div class="acts">
                @for (a of actions(r); track a) {
                  <button type="button" class="act" [disabled]="busyId() !== null" (click)="run(a, r)">{{ busyId() === r.billId ? 'Working…' : actionLabels[a] }}</button>
                }
              </div>
            }
          </td>
        </ng-template>
      </app-table>

      <app-pagination [page]="page()" (pageChange)="onPage($event)" />
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .page__actions { display:flex; align-items:center; gap:10px; flex-wrap:wrap; }
    .dfld { display:flex; align-items:center; gap:6px; font:500 16px var(--font-sans); color:var(--content-fg); }
    .dfld select { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); }
    .blocked { padding:12px 16px; margin:0 0 12px; border-radius:10px; background:var(--danger-bg); color:var(--danger); font-weight:600; }
    .tabs { display:flex; gap:8px; flex-wrap:wrap; margin-bottom:12px; }
    .tab { padding:8px 14px; border:1px solid var(--surface-border); border-radius:999px; background:var(--surface); color:var(--content-fg); font:500 15px var(--font-sans); cursor:pointer; }
    .tab--on { background:var(--brand-600); border-color:var(--brand-600); color:#fff; }
    .tab__n { margin-left:4px; font-weight:700; }
    .mono { font:600 15px var(--font-mono, ui-monospace); }
    .sub { display:block; font-size:13px; color:var(--content-muted); }
    .tag { margin-left:6px; padding:1px 8px; border-radius:6px; font:700 12px var(--font-sans); background:var(--warning-50, #fff4e5); color:var(--warning-700, #8a4b00); }
    .chip { display:inline-block; padding:2px 10px; border-radius:999px; font:600 13px var(--font-sans); background:var(--warning-50, #fff4e5); color:var(--warning-700, #8a4b00); white-space:nowrap; }
    .chip--ok { background:var(--success-50, #e8f6ee); color:var(--success-700, #146c3c); }
    .chip--bad { background:var(--danger-bg); color:var(--danger); }
    .why { max-width:320px; white-space:normal; font-size:14px; }
    .acts { display:flex; gap:6px; flex-wrap:wrap; }
    .act { padding:5px 12px; border:1px solid var(--brand-600); border-radius:8px; background:transparent; color:var(--brand-600); font:600 14px var(--font-sans); cursor:pointer; }
    .act:disabled { opacity:.5; cursor:not-allowed; }
  `]
})
export class EwayBillMonitor implements OnInit {
  private readonly bills = inject(EwayBillService);
  private readonly doing = inject(EwayBillActionsService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly auth = inject(AuthService);

  protected readonly myBranchId = this.auth.user()?.branchId ?? null;
  /** Mirrors the server: `EwayBillServiceImpl` WRITERS or EWAY_BILL_UPDATE. */
  protected readonly mayAct = this.auth.hasAnyRole(['COMPANY_ADMIN', 'BRANCH_MANAGER', 'OPERATOR'])
    || this.auth.permissions().includes('EWAY_BILL_UPDATE');

  protected readonly views = MONITOR_VIEWS;
  protected readonly actionLabels = EWAY_BILL_ACTION_LABELS;
  protected readonly view = signal<MonitorView>('NEEDS_CORRECTION');
  protected readonly counts = signal<Partial<Record<MonitorView, number>>>({});
  protected readonly blockedReason = signal<string | null>(null);
  protected readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly loading = signal(true);
  protected readonly exporting = signal(false);
  protected readonly busyId = signal<string | null>(null);
  protected readonly page = signal<Page<EwayBillMonitorRow>>(emptyPage<EwayBillMonitorRow>());
  protected readonly emptyHint = computed(() => MONITOR_VIEWS.find((v) => v.value === this.view())!.empty);
  private readonly branchId = signal('');
  private pageIndex = 0;
  private loadSub?: Subscription;

  protected readonly columns: TableColumn<EwayBillMonitorRow>[] = [
    { key: 'shipmentNumber', header: 'Shipment' },
    { key: 'consignorName', header: 'Sender' },
    { key: 'ewayBillNumber', header: 'E-Way Bill No.' },
    { key: 'status', header: 'Status' },
    { key: 'validUntil', header: 'Validity' },
    { key: 'lastError', header: 'Reason' },
    { key: 'billId', header: 'Action', width: '190px' }
  ];

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'E-Way Bill Monitor' }]);
    this.masters.options('branches').subscribe((o) => this.branchOptions.set(o));
    this.reload();
  }

  private query(size = 20): PageQuery {
    return { view: this.view(), branchId: this.branchId() || undefined, page: size === ALL_ROWS ? 0 : this.pageIndex, size };
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loading.set(true);
    this.loadSub = this.bills.monitor(this.query()).subscribe({
      next: (p) => {
        // The last row of a later page was dealt with: step back instead of showing an empty page.
        if (!p.content.length && this.pageIndex > 0) { this.pageIndex--; this.load(); return; }
        this.page.set(p);
        this.loading.set(false);
      },
      error: () => this.loading.set(false)
    });
  }

  private reload(): void {
    this.load();
    this.bills.monitorCounts(this.branchId() || undefined).subscribe({
      next: (c) => { this.counts.set(c.counts); this.blockedReason.set(c.accountBlockedReason ?? null); },
      error: () => { /* the list itself reports the problem */ }
    });
  }

  protected open(view: MonitorView): void { this.view.set(view); this.pageIndex = 0; this.reload(); }
  protected onBranch(e: Event): void { this.branchId.set((e.target as HTMLSelectElement).value); this.pageIndex = 0; this.reload(); }
  protected onPage(i: number): void { this.pageIndex = i; this.load(); }

  protected actions(r: EwayBillMonitorRow): EwayBillAction[] { return actionsFor(r); }
  protected validity(r: EwayBillMonitorRow): string { return validityText(r); }
  protected nextTry(iso: string): string { return nextTryText(iso); }
  protected words(code: string): string { const s = code.replace(/_/g, ' ').toLowerCase(); return s.charAt(0).toUpperCase() + s.slice(1); }
  protected branchLabel(id: string | null | undefined): string { return this.branchOptions().find((o) => o.value === id)?.label ?? '—'; }

  protected run(action: EwayBillAction, r: EwayBillMonitorRow): void {
    this.busyId.set(r.billId);
    this.doing.run(action, r.billId).subscribe({
      next: (changed) => { if (changed) this.reload(); },
      complete: () => this.busyId.set(null),
      error: () => this.busyId.set(null)
    });
  }

  /** Every bill in this view (`ALL_ROWS` fetches page by page), as .xlsx. The bill number is
   *  text, so Excel keeps all 12 digits. */
  protected exportExcel(): void {
    this.exporting.set(true);
    this.bills.monitor(this.query(ALL_ROWS)).subscribe({
      next: (p) => {
        exportReportXlsx<EwayBillMonitorRow>({
          filename: `eway-bill-monitor-${this.view().toLowerCase()}`, title: 'E-Way Bill Monitor',
          filters: [`View: ${MONITOR_VIEWS.find((v) => v.value === this.view())?.label ?? this.view()}`,
            ...(this.branchId() ? [`Branch: ${this.branchLabel(this.branchId())}`] : [])],
          columns: [
            { header: 'Shipment', value: (r) => r.shipmentNumber },
            { header: 'Shipment Status', value: (r) => words(r.shipmentStatus) },
            { header: 'Sender', value: (r) => r.consignorName ?? '' },
            { header: 'Branch', value: (r) => this.branchLabel(r.bookingBranchId) },
            { header: 'E-Way Bill No.', value: (r) => r.ewayBillNumber ?? '' },
            { header: 'Test Bill', value: (r) => r.testBill ? 'TEST' : '' },
            { header: 'Status', value: (r) => words(r.status) },
            { header: 'Validity', value: (r) => formatDateTime(r.validUntil) },
            { header: 'Next Try', value: (r) => formatDateTime(r.nextRetryAt) },
            { header: 'Reason', value: (r) => r.lastError ?? '' }
          ],
          rows: p.content
        });
        this.exporting.set(false);
        this.notify.info(`Exported ${p.content.length} E-Way Bill(s).`);
      },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Export failed.', err)); }
    });
  }

}
