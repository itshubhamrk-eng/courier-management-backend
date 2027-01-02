import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormControl } from '@angular/forms';
import { MatIconModule } from '@angular/material/icon';
import { Router, RouterLink } from '@angular/router';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { StatisticCard } from '@shared/components/statistic-card/statistic-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { NotificationService } from '@core/services/notification.service';
import { downloadXlsx } from '@shared/utils/xlsx-export.util';
import { localIsoDate } from '@shared/utils/date.util';
import { isVendorBranch } from '@shared/utils/branch-label.util';
import { VendorCodes } from '@shared/services/vendor-codes.service';
import { OperationsSummary as Summary, StageDetail, filterLines, loadAllStageDetails, operationsWorkbook } from './operations-export';
import { withReason } from '@shared/utils/error-reason.util';

/**
 * Operations Dashboard — all-time pipeline counts (no date filter). Click a count to see its
 * LR cards grouped by the branch the shipment is currently at; the table below gives the same counts per
 * branch. Company-wide, COMPANY_ADMIN only.
 */
@Component({
  selector: 'app-operations-dashboard',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [StatisticCard, RouterLink, UiAutocomplete, MatIconModule, UiButton],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Operations Dashboard</h1>
          <p class="text-caption">{{ total() }} shipment(s) pending across the pipeline, {{ from() || to() ? 'booked ' + (from() || '…') + ' to ' + (to() || '…') : 'all dates' }}{{ branchLabel() ? ' · ' + branchLabel() : '' }}. Click a count to see its LRs by branch.</p></div>
        <div class="page__actions">
          <app-autocomplete class="branchac" [control]="branchCtrl" [options]="branchOptions()" placeholder="All branches — type to search" panelWidth="520px" />
          <label class="dfld">From <input type="date" [value]="from()" (change)="onFrom($event)" /></label>
          <label class="dfld">To <input type="date" [value]="to()" (change)="onTo($event)" /></label>
          @if (branchId() || from() || to()) { <button type="button" class="clear" (click)="clear()">Clear</button> }
          <a class="link" routerLink="/reports/branch-operations">Branch Operations Report →</a>
          <app-button variant="stroked" icon="download" [loading]="exporting()" [disabled]="!summary()" (pressed)="exportXlsx()">Download Excel</app-button>
        </div>
      </header>

      @if (error()) { <p class="err">Could not load the operations counts.</p> }

      <section class="grid">
        @for (s of summary()?.stages ?? []; track s.stage) {
          <app-statistic-card [label]="s.label" [value]="s.count" [icon]="look[s.stage].icon" [tone]="look[s.stage].tone"
                              [loading]="!summary()" [clickable]="true" [class.sel]="selected() === s.stage"
                              (activate)="select(s.stage)" />
        }
      </section>

      @if (selected()) {
        <section class="detail">
          <h2 class="text-h2">{{ detail()?.label ?? '' }} — LRs by branch
            @if (detail()) { <span class="muted">({{ detail()!.total }})</span> }</h2>
          @if (detailLoading()) { <p class="muted">Loading…</p> }
          @else if (detail() && detail()!.groups.length === 0) { <p class="muted">Nothing pending.</p> }
          @for (g of detail()?.groups ?? []; track g.branchId ?? 'none') {
            <section class="bcard">
              <header class="bcard__head">
                <span class="bcard__icon"><mat-icon>store</mat-icon></span>
                <div class="bcard__id">
                  <h3 class="bcard__name">{{ g.branchName }}</h3>
                  <p class="bcard__sub">
                    @if (g.branchCode && !isVendor(g.branchId, g.branchCode)) { <span class="chip">{{ g.branchCode }}</span> }
                    @if (info(g.branchId)?.branchType; as t) { <span class="chip chip--type">{{ t }}</span> }
                    @if (info(g.branchId)?.city) { <span><mat-icon class="mi">place</mat-icon>{{ info(g.branchId)!.city }}</span> }
                    @if (info(g.branchId)?.branchUserName) { <span><mat-icon class="mi">person</mat-icon>{{ info(g.branchId)!.branchUserName }}</span> }
                  </p>
                </div>
                <div class="bcard__count"><span class="bcard__n">{{ g.count }}</span><span class="bcard__l">LR(s)</span></div>
              </header>
              <div class="tablewrap">
                <table class="tbl tbl--lr">
                  <thead>
                    <tr>
                      <th class="idx">#</th><th>Shipment No.</th><th>Booking Date</th><th>From</th><th>To</th>
                      <th>Sender</th><th>Receiver</th><th class="num">Pkgs</th><th>Status</th><th class="act">Action</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (c of g.lrs; track c.id; let i = $index) {
                      <tr class="row" (click)="open(c.id)">
                        <td class="idx">{{ i + 1 }}</td>
                        <td class="mono">{{ c.shipmentNumber }}</td>
                        <td>{{ c.bookingDate }}</td>
                        <td>{{ c.fromCity || '—' }}</td>
                        <td>{{ c.toCity || '—' }}</td>
                        <td>{{ c.senderName || '—' }}</td>
                        <td>{{ c.receiverName || '—' }}</td>
                        <td class="num">{{ c.numberOfPackages ?? '—' }}</td>
                        <td><span class="st">{{ c.status.split('_').join(' ') }}</span></td>
                        <td class="act">
                          <button type="button" class="fu" title="Create follow-up for this LR" (click)="followUp($event, c.id, g.branchId)">
                            <mat-icon class="mi">event_repeat</mat-icon> Follow-up
                          </button>
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
              @if (g.truncated) { <p class="muted bcard__note">Showing first {{ g.lrs.length }} of {{ g.count }}.</p> }
            </section>
          }
        </section>
      }

    </div>
  `,
  styles: [`
    .dfld { display:flex; align-items:center; gap:6px; font:500 15px var(--font-sans); color:var(--content-fg); }
    .dfld input, .dfld select { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 15px var(--font-sans); color:var(--content-fg); max-width:220px; }
    .clear { height:38px; padding:0 12px; cursor:pointer; background:transparent; border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:600 14px var(--font-sans); color:var(--content-fg); }
    .link { font:600 15px var(--font-sans); color:var(--brand-600); text-decoration:none; }
    .err { color: var(--danger-600, #b00020); }
    .muted { color: var(--content-muted); font-weight: 400; }
    .grid { display:grid; grid-template-columns:repeat(4, minmax(0,1fr)); gap:18px; margin-bottom:22px; grid-auto-rows:1fr; }
    .grid app-statistic-card { display:block; min-height:116px; }
    .grid app-statistic-card ::ng-deep .stat { height:100%; box-sizing:border-box; }
    .sel { outline:2px solid var(--brand-500); outline-offset:2px; border-radius:var(--r-card, 20px); }
    @media (max-width:1100px){ .grid{grid-template-columns:repeat(2,1fr)} }
    @media (max-width:560px){ .grid{grid-template-columns:1fr} }
    .detail { margin-bottom:22px; }
    .bcard { margin:16px 0; background:var(--surface); border:1px solid var(--surface-border); border-radius:18px;
      box-shadow:var(--shadow-clay-sm); overflow:hidden; }
    .bcard__head { display:flex; align-items:center; gap:14px; padding:14px 18px;
      background:linear-gradient(135deg, var(--brand-50), var(--surface)); border-bottom:1px solid var(--surface-border); }
    .bcard__icon { display:grid; place-items:center; width:44px; height:44px; border-radius:14px; flex-shrink:0;
      background:linear-gradient(155deg, var(--brand-400), var(--brand-600)); box-shadow:var(--shadow-clay-sm); }
    .bcard__icon mat-icon { color:#fff; }
    .bcard__id { flex:1; min-width:0; }
    .bcard__name { margin:0; font:700 18px var(--font-sans); color:var(--content-fg); }
    .bcard__sub { margin:4px 0 0; display:flex; align-items:center; gap:12px; flex-wrap:wrap; font:400 14px var(--font-sans); color:var(--content-muted); }
    .bcard__sub span { display:inline-flex; align-items:center; gap:3px; }
    .mi { font-size:16px; width:16px; height:16px; }
    .chip { padding:1px 9px; border-radius:10px; background:var(--brand-100); color:var(--brand-700); font:600 13px var(--font-sans); }
    .chip--type { background:var(--surface-muted); color:var(--content-fg); }
    .bcard__count { text-align:right; display:flex; flex-direction:column; }
    .bcard__n { font:700 26px/1 var(--font-sans); color:var(--brand-600); }
    .bcard__l { font:500 13px var(--font-sans); color:var(--content-muted); }
    .act { text-align:right; }
    .fu { display:inline-flex; align-items:center; gap:4px; height:30px; padding:0 10px; cursor:pointer; white-space:nowrap;
      background:transparent; border:1px solid var(--surface-border); border-radius:var(--r-field);
      font:600 13px var(--font-sans); color:var(--brand-600); }
    .fu:hover { border-color:var(--brand-600); background:var(--brand-50); }
    .bcard .tablewrap .tbl { border:0; }
    .bcard__note { padding:8px 18px; margin:0; }
    .mono { font:600 15px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .awb { color:var(--brand-600); font-size:13px; }
    .line { font:400 14px var(--font-sans); color:var(--content-fg); }
    .meta { font:400 13px var(--font-sans); color:var(--content-muted); }
    .tablewrap { overflow-x:auto; }
    .tbl { width:100%; border-collapse:collapse; background:var(--surface); border:1px solid var(--surface-border); }
    .tbl th, .tbl td { padding:9px 12px; border-bottom:1px solid var(--surface-border); font:400 15px var(--font-sans); color:var(--content-fg); }
    .tbl th { font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.04em; border-bottom:2px solid var(--brand-200); white-space:nowrap; text-align:left; }
    .num { text-align:right; }
    .idx { width:44px; color:var(--content-muted); }
    .tbl--lr th, .tbl--lr td { white-space:nowrap; padding:7px 12px; font-size:14px; }
    .tbl--lr td:nth-child(7), .tbl--lr td:nth-child(8) { white-space:normal; min-width:120px; }
    .tbl--lr .row { cursor:pointer; }
    .tbl--lr .row:hover td { background:var(--surface-muted, rgba(0,0,0,.04)); }
    .st { font:600 12px var(--font-sans); padding:2px 8px; border-radius:10px; background:var(--surface-muted, rgba(0,0,0,.06)); color:var(--content-fg); }
    .total td { font-weight:700; }
  `]
})
export class OperationsDashboard implements OnInit {
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly masters = inject(MasterDataService);
  private readonly notify = inject(NotificationService);
  protected readonly exporting = signal(false);

  protected readonly look: Record<string, { icon: string; tone: 'brand' | 'success' | 'warning' | 'danger' | 'info' }> = {
    BOOKED: { icon: 'inventory_2', tone: 'info' },
    PENDING_MANIFEST_FINALIZATION: { icon: 'fact_check', tone: 'warning' },
    PENDING_MANIFEST_INSCAN: { icon: 'local_shipping', tone: 'warning' },
    IN_SCAN: { icon: 'qr_code_scanner', tone: 'brand' },
    OUT_FOR_DELIVERY: { icon: 'delivery_dining', tone: 'danger' },
    PENDING_POD_UPLOAD: { icon: 'upload_file', tone: 'success' }
  };
  protected readonly branchOptions = signal<{ value: string; label: string }[]>([]);
  protected readonly branchCtrl = new FormControl<string>('', { nonNullable: true });
  protected readonly branchId = signal('');
  protected readonly from = signal('');
  protected readonly to = signal('');
  private readonly branchInfo = signal<Record<string, { branchType?: string; city?: string | null; branchUserName?: string | null }>>({});
  protected info(id: string | null) { return id ? this.branchInfo()[id] : undefined; }
  /** A vendor's code is not shown (owner, 2027-01-01). */
  protected isVendor(id: string | null, code?: string | null): boolean {
    return isVendorBranch(this.info(id) ?? {}) || this.vendorCodes.isVendor(code, id);
  }
  private readonly vendorCodes = inject(VendorCodes);
  protected readonly branchLabel = () => this.branchOptions().find((o) => o.value === this.branchId())?.label ?? '';
  protected readonly summary = signal<Summary | null>(null);
  protected readonly error = signal(false);
  protected readonly selected = signal<string | null>(null);
  protected readonly detail = signal<StageDetail | null>(null);
  protected readonly total = () => (this.summary()?.stages ?? []).reduce((n, x) => n + x.count, 0);
  protected readonly detailLoading = signal(false);

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'Operations Dashboard' }]);
    this.masters.branchDirectory().subscribe((list) => this.branchInfo.set(
      Object.fromEntries(list.map((b) => [b.id, { branchType: b.branchType, city: b.city, branchUserName: b.branchUserName }]))));
    this.masters.options('branches').subscribe((o) => this.branchOptions.set(o as { value: string; label: string }[]));
    // The control holds the typed text until an option is picked: only an exact option value
    // (a pick) or empty (cleared) changes the filter.
    this.branchCtrl.valueChanges.subscribe((v) => {
      const picked = this.branchOptions().some((o) => o.value === v);
      if ((picked || !v) && v !== this.branchId()) { this.branchId.set(v ?? ''); this.reload(); }
    });
    this.loadSummary();
  }

  private query(): Record<string, string> {
    const q: Record<string, string> = {};
    if (this.branchId()) { q['branchId'] = this.branchId(); }
    if (this.from()) { q['from'] = this.from(); }
    if (this.to()) { q['to'] = this.to(); }
    return q;
  }

  private loadSummary(): void {
    this.error.set(false);
    this.api.get<Summary>(API.operationsDashboard, this.query()).subscribe({
      next: (s) => this.summary.set(s),
      error: () => this.error.set(true)
    });
  }

  private reload(): void {
    this.loadSummary();
    const stage = this.selected();
    if (stage) { this.select(stage); }
  }

  onFrom(e: Event): void { this.from.set((e.target as HTMLInputElement).value); this.reload(); }
  onTo(e: Event): void { this.to.set((e.target as HTMLInputElement).value); this.reload(); }
  clear(): void { this.from.set(''); this.to.set(''); if (this.branchId()) { this.branchCtrl.setValue(''); } else { this.reload(); } }

  select(stage: string): void {
    this.selected.set(stage);
    this.detail.set(null);
    this.detailLoading.set(true);
    this.api.get<StageDetail>(`${API.operationsDashboard}/${stage}/shipments`, this.query()).subscribe({
      next: (d) => { if (this.selected() === stage) { this.detail.set(d); this.detailLoading.set(false); } },
      error: () => { this.detailLoading.set(false); }
    });
  }

  followUp(e: Event, shipmentId: string, branchId: string | null): void {
    e.stopPropagation();
    this.router.navigate(['/follow-ups/new'], { queryParams: branchId ? { shipmentId, branchId } : { shipmentId } });
  }

  open(id: string): void { this.router.navigate(['/shipments', id]); }

  /** Excel workbook of what the page shows, for the filters in force: stage counts, counts per
   *  branch, and every pending shipment (no 100-per-branch cap). */
  exportXlsx(): void {
    const s = this.summary();
    if (!s) { return; }
    this.exporting.set(true);
    loadAllStageDetails(this.api, s, this.query()).subscribe({
      next: (details) => {
        const sheets = operationsWorkbook(s, details, filterLines(this.from(), this.to(), this.branchLabel()),
          (b) => this.isVendor(b.branchId, b.branchCode));
        downloadXlsx(`operations-dashboard-${localIsoDate()}.xlsx`, sheets);
        this.exporting.set(false);
        this.notify.info(`Downloaded ${sheets[2]?.rows.length ?? 0} shipment(s) across ${s.stages.filter((x) => x.count > 0).length} stage(s).`);
      },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Download failed.', err)); }
    });
  }
}
