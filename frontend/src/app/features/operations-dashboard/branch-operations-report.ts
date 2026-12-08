import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { forkJoin, of } from 'rxjs';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { downloadCsv } from '@shared/utils/csv-export.util';
import { localIsoDate } from '@shared/utils/date.util';

interface StageCount { stage: string; label: string; count: number; }
interface BranchRow { branchId: string | null; branchCode: string | null; branchName: string; counts: Record<string, number>; }
interface Summary { stages: StageCount[]; branches: BranchRow[]; }
interface LrCard {
  id: string; shipmentNumber: string; trackingNumber: string; bookingDate: string; status: string;
  senderName: string | null; receiverName: string | null; fromCity: string | null; toCity: string | null;
  numberOfPackages: number | null;
}
interface BranchGroup { branchId: string | null; branchName: string; count: number; truncated: boolean; lrs: LrCard[]; }
interface StageDetail { stage: string; label: string; total: number; groups: BranchGroup[]; }
interface LrRow extends LrCard { branch: string; }

/**
 * Branch Operations Report — the Operations Dashboard's all-time stage counts, one row per
 * branch (the branch the shipment is currently at, in that status). Company-wide,
 * COMPANY_ADMIN only.
 */
@Component({
  selector: 'app-branch-operations-report',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, UiButton],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Branch Operations Report</h1>
          <p class="text-caption">{{ summary()?.branches?.length ?? 0 }} branch(es). Pending counts ({{ from() || to() ? 'booked ' + (from() || '…') + ' to ' + (to() || '…') : 'all dates' }}), by the branch the shipment is currently at.</p></div>
        <div class="page__actions">
          <label class="dfld">From <input type="date" [value]="from()" (change)="onFrom($event)" /></label>
          <label class="dfld">To <input type="date" [value]="to()" (change)="onTo($event)" /></label>
          @if (from() || to()) { <button type="button" class="clear" (click)="clear()">Clear</button> }
          <a class="link" routerLink="/reports/operations-dashboard">← Operations Dashboard</a>
          <app-button variant="stroked" icon="download" [disabled]="!summary()" (pressed)="exportCsv()">Export Counts</app-button>
          <app-button variant="stroked" icon="download" [loading]="exportingShipments()" [disabled]="!summary()" (pressed)="exportShipments()">Export Shipments</app-button>
        </div>
      </header>

      @if (error()) { <p class="err">Could not load the report.</p> }
      @else if (!summary()) { <p class="muted">Loading…</p> }

      @if (summary(); as s) {
        <div class="tablewrap">
          <table class="tbl">
            <thead>
              <tr>
                <th class="idx">#</th><th>Branch</th>
                @for (st of s.stages; track st.stage) { <th class="num">{{ st.label }}</th> }
              </tr>
            </thead>
            <tbody>
              @for (b of s.branches; track b.branchId ?? 'none'; let i = $index) {
                <tr>
                  <td class="idx">{{ i + 1 }}</td>
                  <td>{{ b.branchName }}@if (b.branchCode) { <span class="muted"> · {{ b.branchCode }}</span> }</td>
                  @for (st of s.stages; track st.stage) {
                    <td class="num">
                      @if ((b.counts[st.stage] ?? 0) > 0 && b.branchId) {
                        <button type="button" class="cnt" [class.cnt--on]="sel()?.stage === st.stage && sel()?.branchId === b.branchId"
                                (click)="show(st, b.branchId, b.branchName)">{{ b.counts[st.stage] }}</button>
                      } @else { {{ b.counts[st.stage] ?? 0 }} }
                    </td>
                  }
                </tr>
              } @empty {
                <tr><td [attr.colspan]="s.stages.length + 2" class="muted">No data.</td></tr>
              }
              <tr class="total">
                <td></td><td>Total</td>
                @for (st of s.stages; track st.stage) {
                  <td class="num">
                    @if (st.count > 0) {
                      <button type="button" class="cnt" [class.cnt--on]="sel()?.stage === st.stage && !sel()?.branchId"
                              (click)="show(st, null, 'All branches')">{{ st.count }}</button>
                    } @else { 0 }
                  </td>
                }
              </tr>
            </tbody>
          </table>
        </div>
      }

      @if (sel(); as c) {
        <section class="detail" id="lr-detail">
          <div class="detail__head">
            <h2 class="text-h2">{{ c.label }} — {{ c.branchName }} <span class="muted">({{ rows().length }}{{ truncated() ? '+' : '' }})</span></h2>
            <button type="button" class="clear" (click)="close()">Close</button>
          </div>
          @if (detailLoading()) { <p class="muted">Loading…</p> }
          @else {
            <div class="tablewrap">
              <table class="tbl tbl--lr">
                <thead>
                  <tr>
                    <th class="idx">#</th><th>Shipment No.</th><th>AWB</th><th>Booking Date</th>
                    @if (!c.branchId) { <th>Branch</th> }
                    <th>From</th><th>To</th><th>Sender</th><th>Receiver</th><th class="num">Pkgs</th><th>Status</th>
                  </tr>
                </thead>
                <tbody>
                  @for (r of rows(); track r.id; let i = $index) {
                    <tr class="row" (click)="open(r.id)">
                      <td class="idx">{{ i + 1 }}</td>
                      <td class="mono">{{ r.shipmentNumber }}</td>
                      <td class="mono awb">{{ r.trackingNumber }}</td>
                      <td>{{ r.bookingDate }}</td>
                      @if (!c.branchId) { <td>{{ r.branch }}</td> }
                      <td>{{ r.fromCity || '—' }}</td>
                      <td>{{ r.toCity || '—' }}</td>
                      <td>{{ r.senderName || '—' }}</td>
                      <td>{{ r.receiverName || '—' }}</td>
                      <td class="num">{{ r.numberOfPackages ?? '—' }}</td>
                      <td><span class="st">{{ r.status.split('_').join(' ') }}</span></td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (truncated()) { <p class="muted">Showing the first 100 LRs of each branch.</p> }
          }
        </section>
      }
    </div>
  `,
  styles: [`
    .dfld { display:flex; align-items:center; gap:6px; font:500 15px var(--font-sans); color:var(--content-fg); }
    .dfld input { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 15px var(--font-sans); color:var(--content-fg); }
    .clear { height:38px; padding:0 12px; cursor:pointer; background:transparent; border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:600 14px var(--font-sans); color:var(--content-fg); }
    .link { font:600 15px var(--font-sans); color:var(--brand-600); text-decoration:none; }
    .err { color: var(--danger-600, #b00020); }
    .muted { color: var(--content-muted); font-weight: 400; }
    .tablewrap { overflow-x:auto; }
    .tbl { width:100%; border-collapse:collapse; background:var(--surface); border:1px solid var(--surface-border); }
    .tbl th, .tbl td { padding:9px 10px; border-bottom:1px solid var(--surface-border); font:400 15px var(--font-sans); color:var(--content-fg); }
    .tbl th { font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.04em; border-bottom:2px solid var(--brand-200); text-align:left; vertical-align:bottom; }
    .tbl td:nth-child(2) { min-width:200px; }
    .num { text-align:right; }
    .idx { width:44px; color:var(--content-muted); }
    .total td { font-weight:700; }
    .cnt { min-width:38px; padding:2px 10px; cursor:pointer; background:var(--brand-50); border:1px solid transparent;
      border-radius:10px; font:700 15px var(--font-sans); color:var(--brand-700); }
    .cnt:hover, .cnt--on { border-color:var(--brand-600); background:var(--brand-100); }
    .detail__head { display:flex; justify-content:space-between; align-items:center; gap:12px; margin-bottom:10px; }
    .tbl--lr th, .tbl--lr td { white-space:nowrap; padding:7px 12px; font-size:14px; }
    .tbl--lr td:nth-child(n+6) { white-space:normal; }
    .tbl--lr .row { cursor:pointer; }
    .tbl--lr .row:hover td { background:var(--surface-muted, rgba(0,0,0,.04)); }
    .mono { font:600 14px var(--font-mono, ui-monospace); }
    .awb { color:var(--brand-600); }
    .st { font:600 12px var(--font-sans); padding:2px 8px; border-radius:10px; background:var(--surface-muted, rgba(0,0,0,.06)); }
  `]
})
export class BranchOperationsReport implements OnInit {
  private readonly api = inject(ApiService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);

  protected readonly summary = signal<Summary | null>(null);
  protected readonly error = signal(false);
  protected readonly from = signal('');
  protected readonly to = signal('');
  protected readonly sel = signal<{ stage: string; label: string; branchId: string | null; branchName: string } | null>(null);
  protected readonly rows = signal<LrRow[]>([]);
  protected readonly truncated = signal(false);
  protected readonly detailLoading = signal(false);
  protected readonly exportingShipments = signal(false);

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'Branch Operations Report' }]);
    this.load();
  }

  private load(): void {
    this.error.set(false);
    this.close();
    const q: Record<string, string> = {};
    if (this.from()) { q['from'] = this.from(); }
    if (this.to()) { q['to'] = this.to(); }
    this.api.get<Summary>(API.operationsDashboard, q).subscribe({
      next: (s) => this.summary.set(s),
      error: () => this.error.set(true)
    });
  }

  private dateQuery(): Record<string, string> {
    const q: Record<string, string> = {};
    if (this.from()) { q['from'] = this.from(); }
    if (this.to()) { q['to'] = this.to(); }
    return q;
  }

  /** Count clicked: list that stage's shipments for the branch (or every branch for the Total row). */
  show(st: StageCount, branchId: string | null, branchName: string): void {
    this.sel.set({ stage: st.stage, label: st.label, branchId, branchName });
    this.rows.set([]);
    this.detailLoading.set(true);
    const q = this.dateQuery();
    if (branchId) { q['branchId'] = branchId; }
    this.api.get<StageDetail>(`${API.operationsDashboard}/${st.stage}/shipments`, q).subscribe({
      next: (d) => {
        const cur = this.sel();
        if (!cur || cur.stage !== st.stage || cur.branchId !== branchId) { return; }
        this.rows.set(d.groups.flatMap((g) => g.lrs.map((l) => ({ ...l, branch: g.branchName }))));
        this.truncated.set(d.groups.some((g) => g.truncated));
        this.detailLoading.set(false);
        setTimeout(() => document.getElementById('lr-detail')?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
      },
      error: () => this.detailLoading.set(false)
    });
  }

  close(): void { this.sel.set(null); this.rows.set([]); }
  open(id: string): void { this.router.navigate(['/shipments', id]); }

  onFrom(e: Event): void { this.from.set((e.target as HTMLInputElement).value); this.load(); }
  onTo(e: Event): void { this.to.set((e.target as HTMLInputElement).value); this.load(); }
  clear(): void { this.from.set(''); this.to.set(''); this.load(); }

  /** Every shipment behind every count (no 100-per-branch cap), one row each, with the stage and
   *  branch totals alongside so the Excel sheet carries the counts too. */
  exportShipments(): void {
    const s = this.summary();
    if (!s) { return; }
    this.exportingShipments.set(true);
    const q = { ...this.dateQuery(), all: 'true' };
    const stages = s.stages.filter((st) => st.count > 0);
    (stages.length ? forkJoin(stages.map((st) => this.api.get<StageDetail>(`${API.operationsDashboard}/${st.stage}/shipments`, q))) : of([] as StageDetail[]))
      .subscribe({
        next: (details) => {
          const header = ['stage', 'stageCount', 'branch', 'branchCount', 'shipmentNumber', 'trackingNumber', 'bookingDate',
            'fromCity', 'toCity', 'sender', 'receiver', 'quantity', 'status'];
          const lines: (string | number)[][] = [];
          for (const d of details) {
            for (const g of d.groups) {
              for (const l of g.lrs) {
                lines.push([d.label, d.total, g.branchName, g.count, l.shipmentNumber, l.trackingNumber, l.bookingDate,
                  l.fromCity ?? '', l.toCity ?? '', l.senderName ?? '', l.receiverName ?? '',
                  l.numberOfPackages ?? '', l.status.split('_').join(' ')]);
              }
            }
          }
          downloadCsv(`branch-operations-shipments-${localIsoDate()}.csv`, header, lines, [11]);
          this.exportingShipments.set(false);
          this.notify.info(`Exported ${lines.length} shipment row(s) across ${stages.length} stage(s).`);
        },
        error: () => { this.exportingShipments.set(false); this.notify.error('Export failed.'); }
      });
  }

  exportCsv(): void {
    const s = this.summary();
    if (!s) { return; }
    const header = ['branch', 'branchCode', ...s.stages.map((x) => x.label)];
    const rows = s.branches.map((b) => [b.branchName, b.branchCode ?? '', ...s.stages.map((x) => b.counts[x.stage] ?? 0)]);
    rows.push(['Total', '', ...s.stages.map((x) => x.count)]);
    downloadCsv(`branch-operations-report-${localIsoDate()}.csv`, header, rows);
    this.notify.info(`Exported ${s.branches.length} branch(es).`);
  }
}
