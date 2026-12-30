import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { FormControl } from '@angular/forms';
import { Observable, Subscription } from 'rxjs';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ALL_ROWS, Page, PageQuery, emptyPage } from '@core/models/page.model';
import { Manifest, ManifestSummaryStats, Shipment, ShipmentSummaryStats } from '@core/models/shipment.model';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { ShipmentStatusBadge } from '@features/shipment/components/shipment-status-badge';
import { excludingCancelled } from '@features/reports/non-cancelled.util';
import { TableColumn, UiTable } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSearch } from '@shared/components/ui-search/ui-search';
import { SelectOption, UiSelect } from '@shared/components/ui-select/ui-select';
import { dateRange, exportReportXlsx, formatDate, formatDateTime, num, words } from '@shared/utils/report-export.util';
import { localIsoDate } from '@shared/utils/date.util';
import { branchLabel } from '@shared/utils/branch-label.util';
import { isTbbLabel } from '@core/utils/tbb.util';
import { HubOperationsService } from './hub-operations.service';
import { HubReceivedRow, HubReceivedTotals } from './hub-operations.model';

export type HubReportTab = 'received' | 'booked' | 'manifests';

/**
 * Hub Reports — three tabs for one hub over a date range: shipments received (in-scanned)
 * at the hub, shipments booked at the hub, and manifests created at the hub. A hub login
 * always sees its own hub (the server enforces it too); a user with no branch of their own
 * (a company admin) picks a hub first. Every tab exports every filtered row.
 */
@Component({
  selector: 'app-hub-reports',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, UiTable, UiPagination, UiButton, UiSearch, UiSelect, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Hub Reports</h1>
          <p class="text-caption">{{ hubId() ? hubName(hubId()) : 'Pick a hub to see its reports.' }}</p></div>
        <div class="page__actions">
          @if (canPickHub) {
            <div class="hubpick"><app-select [control]="hubControl" label="Hub" [options]="hubOptions()" placeholder="Pick a hub…" /></div>
          }
          <label class="dfld">From <input type="date" [value]="from()" (change)="onFrom($event)" /></label>
          <label class="dfld">To <input type="date" [value]="to()" (change)="onTo($event)" /></label>
          <app-button variant="stroked" icon="download" [loading]="exporting()" [disabled]="!hubId()" (pressed)="exportExcel()">Export Excel</app-button>
        </div>
      </header>

      <nav class="tabs" role="tablist">
        @for (t of tabs; track t.key) {
          <button type="button" role="tab" class="tab" [class.tab--on]="tab() === t.key" [attr.aria-selected]="tab() === t.key"
                  (click)="selectTab(t.key)">{{ t.label }}</button>
        }
      </nav>

      <div class="toolbar"><app-search [placeholder]="searchHint()" (changed)="onSearch($event)" /></div>

      @if (!hubId()) {
        <p class="empty">{{ canPickHub ? 'Pick a hub above.' : 'No hub assigned to your login — ask an admin.' }}</p>
      } @else {
        @switch (tab()) {
          @case ('received') {
            <div class="stats">
              <div class="stat"><span class="stat__l">Shipments</span><span class="stat__v">{{ receivedTotals()?.count ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Boxes</span><span class="stat__v">{{ receivedTotals()?.boxes ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Weight</span>
                <span class="stat__v">{{ receivedTotals() ? (receivedTotals()!.weight | number: '1.3-3') + ' kg' : '—' }}</span></div>
            </div>
            <app-table [dense]="true" [columns]="receivedColumns" [rows]="received().content" [loading]="loading()"
                       [startIndex]="received().page * received().size"
                       emptyTitle="Nothing received" emptyHint="No shipment was received at this hub in these dates.">
              <ng-template #row let-r>
                <td class="nowrap">{{ r.receivedAt | date: 'dd MMM yyyy, HH:mm' }}</td>
                <td><span class="main mono">{{ r.shipmentNumber }}</span><span class="sub">{{ r.trackingNumber }}</span></td>
                <td class="mono">{{ r.manifestNumber || '—' }}</td>
                <td>{{ hubName(r.fromBranchId) }}</td>
                <td><span class="main">{{ r.toCity || '—' }}</span><span class="sub">{{ hubName(r.deliveryBranchId) }}</span></td>
                <td class="num">{{ r.boxes ?? '—' }}</td>
                <td class="num">{{ r.weight != null ? (r.weight | number: '1.3-3') + ' kg' : '—' }}</td>
                <td>{{ r.receivedByName || '—' }}</td>
              </ng-template>
            </app-table>
            <app-pagination [page]="received()" (pageChange)="onPage($event)" />
          }
          @case ('booked') {
            <div class="stats">
              <div class="stat"><span class="stat__l">Bookings</span><span class="stat__v">{{ bookedTotals()?.totalCount ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Chargeable Weight</span>
                <span class="stat__v">{{ bookedTotals() ? (bookedTotals()!.totalChargeableWeight | number: '1.3-3') + ' kg' : '—' }}</span></div>
              <div class="stat"><span class="stat__l">Total Amount</span>
                <span class="stat__v">{{ bookedTotals() ? '₹' + (bookedTotals()!.totalNetAmount | number: '1.2-2') : '—' }}</span></div>
            </div>
            <app-table [dense]="true" [columns]="bookedColumns" [rows]="booked().content" [loading]="loading()"
                       [startIndex]="booked().page * booked().size"
                       emptyTitle="No bookings" emptyHint="Nothing was booked at this hub in these dates.">
              <ng-template #row let-s>
                <td class="nowrap">{{ s.bookingDate }}</td>
                <td class="mono">{{ s.shipmentNumber }}</td>
                <td>{{ s.senderName }}</td>
                <td>{{ s.receiverName }}</td>
                <td><span class="main">{{ s.toCity || '—' }}</span><span class="sub">{{ hubName(s.deliveryBranchId) }}</span></td>
                <td class="num">{{ s.numberOfPackages ?? '—' }}</td>
                <td class="num">{{ s.chargeableWeight | number: '1.3-3' }} kg</td>
                <td>{{ paymentModeLabel(s.paymentModeId) }}</td>
                <td class="num">{{ amountLabel(s) }}</td>
                <td><app-shipment-status-badge [status]="s.status" /></td>
              </ng-template>
            </app-table>
            <app-pagination [page]="booked()" (pageChange)="onPage($event)" />
          }
          @case ('manifests') {
            <div class="stats">
              <div class="stat"><span class="stat__l">Manifests</span><span class="stat__v">{{ manifestTotals()?.totalManifests ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Shipments</span><span class="stat__v">{{ manifestTotals()?.totalShipments ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Boxes</span><span class="stat__v">{{ manifestTotals()?.totalPackages ?? '—' }}</span></div>
              <div class="stat"><span class="stat__l">Weight</span>
                <span class="stat__v">{{ manifestTotals() ? (manifestTotals()!.totalWeight | number: '1.3-3') + ' kg' : '—' }}</span></div>
            </div>
            <app-table [dense]="true" [columns]="manifestColumns" [rows]="manifests().content" [loading]="loading()"
                       [startIndex]="manifests().page * manifests().size"
                       emptyTitle="No manifests" emptyHint="No manifest was created at this hub in these dates.">
              <ng-template #row let-m>
                <td class="nowrap">{{ m.createdAt ? (m.createdAt | date: 'dd MMM yyyy, HH:mm') : '—' }}</td>
                <td class="mono">{{ m.manifestNumber }}</td>
                <td>{{ hubName(m.deliveryBranchId) }}</td>
                <td class="num">{{ m.shipmentCount }}</td>
                <td class="num">{{ m.totalPackages }}</td>
                <td class="num">{{ m.totalWeight | number: '1.3-3' }} kg</td>
                <td>{{ m.status }}</td>
                <td class="nowrap">{{ m.dispatchedAt ? (m.dispatchedAt | date: 'dd MMM yyyy, HH:mm') : '—' }}</td>
              </ng-template>
            </app-table>
            <app-pagination [page]="manifests()" (pageChange)="onPage($event)" />
          }
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .page__actions { display:flex; align-items:center; gap:10px; flex-wrap:wrap; }
    .hubpick { min-width:240px; }
    .dfld { display:flex; align-items:center; gap:6px; font:500 16px var(--font-sans); color:var(--content-fg); }
    .dfld input { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); }
    .tabs { display:flex; gap:4px; border-bottom:1px solid var(--surface-border); margin-bottom:12px; flex-wrap:wrap; }
    .tab { border:0; background:transparent; padding:10px 16px; cursor:pointer; font:600 16px var(--font-sans);
      color:var(--content-muted); border-bottom:3px solid transparent; margin-bottom:-1px; }
    .tab--on { color:var(--brand-600); border-bottom-color:var(--brand-600); }
    .toolbar { max-width:420px; margin-bottom:12px; }
    .stats { display:flex; gap:12px; flex-wrap:wrap; margin-bottom:14px; }
    .stat { display:flex; flex-direction:column; gap:4px; padding:12px 18px; min-width:150px;
      background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .stat__l { font:500 15px var(--font-sans); color:var(--content-muted); }
    .stat__v { font:700 23px var(--font-sans); color:var(--content-fg); }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .main, .sub { display:block; }
    .sub { font-size:15px; color:var(--content-muted); }
    .num { text-align:right; white-space:nowrap; }
    .nowrap { white-space:nowrap; }
    .empty { color:var(--content-muted); padding:24px 0; }
  `]
})
export class HubReports implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly masters = inject(MasterDataService);
  private readonly hubService = inject(HubOperationsService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly manifestService = inject(ManifestService);

  private readonly ownBranchId = this.auth.user()?.branchId ?? null;
  /** A login with no branch of its own (a company admin) picks which hub to report on. */
  readonly canPickHub = !this.ownBranchId;
  readonly hubControl = new FormControl<string | null>(null);
  readonly hubOptions = signal<SelectOption[]>([]);
  readonly hubId = signal<string | null>(this.ownBranchId);

  readonly tabs: { key: HubReportTab; label: string }[] = [
    { key: 'received', label: 'Shipments Received at Hub' },
    { key: 'booked', label: 'Shipments Booked at Hub' },
    { key: 'manifests', label: 'Manifests Created at Hub' }
  ];
  readonly tab = signal<HubReportTab>('received');
  readonly from = signal(localIsoDate());
  readonly to = signal(localIsoDate());
  readonly search = signal('');
  private pageIndex = 0;
  private readonly pageSize = 20;

  readonly loading = signal(false);
  readonly exporting = signal(false);
  readonly received = signal<Page<HubReceivedRow>>(emptyPage<HubReceivedRow>());
  readonly receivedTotals = signal<HubReceivedTotals | null>(null);
  readonly booked = signal<Page<Shipment>>(emptyPage<Shipment>());
  readonly bookedTotals = signal<ShipmentSummaryStats | null>(null);
  readonly manifests = signal<Page<Manifest>>(emptyPage<Manifest>());
  readonly manifestTotals = signal<ManifestSummaryStats | null>(null);

  private readonly names = signal<Map<string, string>>(new Map());
  private readonly paymentModes = signal<SelectOption[]>([]);
  private loads = new Subscription();

  readonly receivedColumns: TableColumn<HubReceivedRow>[] = [
    { key: 'receivedAt', header: 'Received' },
    { key: 'shipmentNumber', header: 'Shipment No.' },
    { key: 'manifestNumber', header: 'Manifest No.' },
    { key: 'fromBranchId', header: 'From Branch' },
    { key: 'toCity', header: 'Destination' },
    { key: 'boxes', header: 'Boxes', align: 'right' },
    { key: 'weight', header: 'Weight', align: 'right' },
    { key: 'receivedByName', header: 'Received By' }
  ];
  readonly bookedColumns: TableColumn<Shipment>[] = [
    { key: 'bookingDate', header: 'Date' },
    { key: 'shipmentNumber', header: 'Shipment No.' },
    { key: 'senderName', header: 'Consignor' },
    { key: 'receiverName', header: 'Consignee' },
    { key: 'toCity', header: 'Destination' },
    { key: 'numberOfPackages', header: 'Boxes', align: 'right' },
    { key: 'chargeableWeight', header: 'Weight', align: 'right' },
    { key: 'paymentModeId', header: 'Payment Type' },
    { key: 'netAmount', header: 'Amount', align: 'right' },
    { key: 'status', header: 'Status' }
  ];
  readonly manifestColumns: TableColumn<Manifest>[] = [
    { key: 'createdAt', header: 'Created' },
    { key: 'manifestNumber', header: 'Manifest No.' },
    { key: 'deliveryBranchId', header: 'To Branch' },
    { key: 'shipmentCount', header: 'Shipments', align: 'right' },
    { key: 'totalPackages', header: 'Boxes', align: 'right' },
    { key: 'totalWeight', header: 'Weight', align: 'right' },
    { key: 'status', header: 'Status' },
    { key: 'dispatchedAt', header: 'Dispatched' }
  ];

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Reports' }]);
    this.masters.options('payment-modes').subscribe((o) => this.paymentModes.set(o));
    this.masters.branchDirectory().subscribe((list) => {
      this.names.set(new Map(list.map((b) => [b.id, branchLabel(b)])));
      this.hubOptions.set(list.filter((b) => b.branchType === 'HUB')
        .map((b) => ({ value: b.id, label: branchLabel({ ...b, branchUserName: null }) }))
        .sort((a, b) => a.label.localeCompare(b.label)));
    });
    this.hubControl.valueChanges.subscribe((id) => {
      if (!this.canPickHub) return;
      // While typing, the control holds the typed text — only a picked hub counts.
      const picked = id && this.hubOptions().some((o) => o.value === id) ? id : null;
      if (picked !== this.hubId()) { this.hubId.set(picked); this.reload(); }
    });
    this.reload();
  }

  searchHint(): string {
    return this.tab() === 'manifests' ? 'Search manifest no.…' : 'Search shipment no. / AWB…';
  }

  selectTab(t: HubReportTab): void {
    if (t === this.tab()) return;
    this.tab.set(t);
    this.reload();
  }

  setFrom(v: string): void { this.from.set(v || localIsoDate()); this.reload(); }
  setTo(v: string): void { this.to.set(v || localIsoDate()); this.reload(); }
  onFrom(e: Event): void { this.setFrom((e.target as HTMLInputElement).value); }
  onTo(e: Event): void { this.setTo((e.target as HTMLInputElement).value); }
  onSearch(term: string): void { this.search.set(term.trim()); this.reload(); }
  onPage(i: number): void { this.pageIndex = i; this.load(false); }

  /** Back to the first page, with fresh totals. */
  private reload(): void { this.pageIndex = 0; this.load(true); }

  private load(withTotals: boolean): void {
    this.loads.unsubscribe();
    this.loads = new Subscription();
    if (!this.hubId()) return;
    this.loading.set(true);
    const done = () => this.loading.set(false);
    switch (this.tab()) {
      case 'received':
        this.loads.add(this.receivedQuery(this.pageSize).subscribe({ next: (p) => { this.received.set(p); done(); }, error: done }));
        if (withTotals) this.loads.add(this.hubService.receivedSummary(this.receivedFilter())
          .subscribe({ next: (t) => this.receivedTotals.set(t), error: () => this.receivedTotals.set(null) }));
        break;
      case 'booked':
        this.loads.add(this.bookedQuery(this.pageSize).subscribe({ next: (p) => { this.booked.set(p); done(); }, error: done }));
        if (withTotals) this.loads.add(this.shipmentService.summary(this.bookedFilter())
          .subscribe({ next: (t) => this.bookedTotals.set(t), error: () => this.bookedTotals.set(null) }));
        break;
      case 'manifests':
        this.loads.add(this.manifestQuery(this.pageSize).subscribe({ next: (p) => { this.manifests.set(p); done(); }, error: done }));
        if (withTotals) this.loads.add(this.manifestService.summary(this.manifestFilter())
          .subscribe({ next: (t) => this.manifestTotals.set(t), error: () => this.manifestTotals.set(null) }));
        break;
    }
  }

  private page(size: number): PageQuery {
    return size === ALL_ROWS ? { page: 0, size } : { page: this.pageIndex, size };
  }

  private receivedFilter() {
    return { hubBranchId: this.hubId()!, from: this.from(), to: this.to(), search: this.search() || undefined };
  }
  private bookedFilter() {
    return { status: excludingCancelled(), bookingBranchId: this.hubId()!, bookingDateFrom: this.from(),
      bookingDateTo: this.to(), search: this.search() || undefined };
  }
  private manifestFilter() {
    return { bookingBranchId: this.hubId()!, createdFrom: this.from(), createdTo: this.to(), search: this.search() || undefined };
  }

  private receivedQuery(size: number): Observable<Page<HubReceivedRow>> {
    return this.hubService.receivedReport({ ...this.page(size), ...this.receivedFilter() });
  }
  private bookedQuery(size: number): Observable<Page<Shipment>> {
    const f = this.bookedFilter();
    return this.shipmentService.list({ ...this.page(size), sort: 'bookingDate,desc', ...f,
      status: f.status as unknown as string });
  }
  private manifestQuery(size: number): Observable<Page<Manifest>> {
    return this.manifestService.list({ ...this.page(size), sort: 'createdAt,desc', ...this.manifestFilter() });
  }

  hubName(id: string | null | undefined): string { return (id && this.names().get(id)) || '—'; }
  paymentModeLabel(id: string | null | undefined): string {
    return this.paymentModes().find((o) => o.value === id)?.label ?? '—';
  }
  amountLabel(s: Shipment): string {
    if (isTbbLabel(this.paymentModeLabel(s.paymentModeId))) return 'Credit';
    return s.netAmount != null ? `₹${Number(s.netAmount).toFixed(2)}` : '—';
  }

  /** Every row the filters match, fetched page by page (`ALL_ROWS`), never one page of 100,
   *  written as .xlsx for the open tab. */
  exportExcel(): void {
    if (!this.hubId()) return;
    this.exporting.set(true);
    const fail = () => { this.exporting.set(false); this.notify.error('Export failed.'); };
    const stamp = `${this.from()}-to-${this.to()}`;
    const filters = [`Hub: ${this.hubName(this.hubId())}`, `Date: ${dateRange(this.from(), this.to()) ?? 'any'}`,
      ...(this.search() ? [`Search: ${this.search()}`] : [])];
    const title = this.tabs.find((t) => t.key === this.tab())!.label;
    switch (this.tab()) {
      case 'received':
        this.receivedQuery(ALL_ROWS).subscribe({ next: (p) => {
          exportReportXlsx<HubReceivedRow>({ filename: `hub-received-${stamp}`, title, filters, sheet: 'Received', rows: p.content,
            columns: [
              { header: 'Received', value: (r) => formatDateTime(r.receivedAt) },
              { header: 'Shipment No.', value: (r) => r.shipmentNumber },
              { header: 'AWB', value: (r) => r.trackingNumber ?? '' },
              { header: 'Manifest No.', value: (r) => r.manifestNumber ?? '' },
              { header: 'From Branch', value: (r) => this.hubName(r.fromBranchId) },
              { header: 'Destination', value: (r) => r.toCity ?? '' },
              { header: 'Delivery Branch', value: (r) => this.hubName(r.deliveryBranchId) },
              { header: 'Boxes', value: (r) => num(r.boxes), total: true },
              { header: 'Weight (kg)', value: (r) => num(r.weight), total: true },
              { header: 'Received By', value: (r) => r.receivedByName ?? '' }
            ] });
          this.exported(p.content.length);
        }, error: fail });
        break;
      case 'booked':
        this.bookedQuery(ALL_ROWS).subscribe({ next: (p) => {
          exportReportXlsx<Shipment>({ filename: `hub-booked-${stamp}`, title, filters, sheet: 'Booked', rows: p.content,
            columns: [
              { header: 'Date', value: (s) => formatDate(s.bookingDate) },
              { header: 'Shipment No.', value: (s) => s.shipmentNumber },
              { header: 'Consignor', value: (s) => s.senderName },
              { header: 'Consignee', value: (s) => s.receiverName },
              { header: 'Destination', value: (s) => s.toCity ?? '' },
              { header: 'Delivery Branch', value: (s) => this.hubName(s.deliveryBranchId) },
              { header: 'Boxes', value: (s) => num(s.numberOfPackages), total: true },
              { header: 'Weight (kg)', value: (s) => num(s.chargeableWeight), total: true },
              { header: 'Payment Type', value: (s) => this.paymentModeLabel(s.paymentModeId) },
              { header: 'Amount', value: (s) => isTbbLabel(this.paymentModeLabel(s.paymentModeId)) ? 'Credit' : num(s.netAmount), total: true },
              { header: 'Status', value: (s) => words(s.status) }
            ] });
          this.exported(p.content.length);
        }, error: fail });
        break;
      case 'manifests':
        this.manifestQuery(ALL_ROWS).subscribe({ next: (p) => {
          exportReportXlsx<Manifest>({ filename: `hub-manifests-${stamp}`, title, filters, sheet: 'Manifests', rows: p.content,
            columns: [
              { header: 'Created', value: (m) => formatDateTime(m.createdAt) },
              { header: 'Manifest No.', value: (m) => m.manifestNumber },
              { header: 'To Branch', value: (m) => this.hubName(m.deliveryBranchId) },
              { header: 'Shipments', value: (m) => num(m.shipmentCount), total: true },
              { header: 'Boxes', value: (m) => num(m.totalPackages), total: true },
              { header: 'Weight (kg)', value: (m) => num(m.totalWeight), total: true },
              { header: 'Status', value: (m) => words(m.status) },
              { header: 'Dispatched', value: (m) => formatDateTime(m.dispatchedAt) }
            ] });
          this.exported(p.content.length);
        }, error: fail });
        break;
    }
  }

  private exported(n: number): void {
    this.exporting.set(false);
    this.notify.info(`Exported ${n} row(s).`);
  }
}
