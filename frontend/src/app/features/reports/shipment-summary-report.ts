import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { dateRange, exportReportXlsx, filterLines, formatDate, num, words } from '@shared/utils/report-export.util';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { Shipment, ShipmentSearchRequest } from '@core/models/shipment.model';
import { ALL_ROWS, Page, PageQuery, emptyPage } from '@core/models/page.model';
import { SortState, TableColumn } from '@shared/components/ui-table/ui-table';
import { UiTable } from '@shared/components/ui-table/ui-table';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiDrawer } from '@shared/components/ui-drawer/ui-drawer';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentFilter } from '../shipment/components/shipment-filter';
import { ShipmentStatusBadge } from '../shipment/components/shipment-status-badge';
import { ShipmentService } from '../shipment/shipment.service';
import { excludingCancelled } from './non-cancelled.util';
import { withReason } from '@shared/utils/error-reason.util';

/**
 * Shipment Summary Report — a compact seven-column view (shipment no, booking date, from/to
 * city, receiver, payment mode, quantity, status) of the shipments the filter picks, with a
 * CSV export of the whole filtered result (every page, not just the one on screen).
 */
@Component({
  selector: 'app-shipment-summary-report',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiTable, UiPagination, UiButton, UiDrawer, ShipmentFilter, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Shipment Summary Report</h1>
          <p class="text-caption">{{ page().totalElements }} shipment(s) {{ myBranchId ? 'at your branch' : 'across the company' }}.</p></div>
        <div class="page__actions">
          <app-button variant="stroked" icon="filter_list" (pressed)="filterOpen.set(true)">
            Filters@if (activeFilters()) { <span class="fbadge">{{ activeFilters() }}</span> }
          </app-button>
          <app-button variant="stroked" icon="download" [loading]="exporting()" (pressed)="exportExcel()">Export Excel</app-button>
        </div>
      </header>

      <div class="bar">
        <label class="fld"><span class="fld__l">Search</span>
          <input class="fld__i" type="search" placeholder="Shipment no."
                 [value]="searchText()" (keyup.enter)="applyQuick()" (input)="searchText.set($any($event.target).value)" /></label>
        <label class="fld"><span class="fld__l">To City</span>
          <input class="fld__i" type="search" placeholder="Exact city name"
                 [value]="cityText()" (keyup.enter)="applyQuick()" (input)="cityText.set($any($event.target).value)" /></label>
        <app-button variant="stroked" icon="search" (pressed)="applyQuick()">Apply</app-button>
        @if (searchText() || cityText()) {
          <app-button variant="stroked" icon="close" (pressed)="clearQuick()">Clear</app-button>
        }
      </div>

      <app-table [columns]="columns" [rows]="page().content" [loading]="loading()" [sort]="sort()"
                 [startIndex]="page().page * page().size"
                 emptyTitle="No shipments" emptyHint="Nothing matches this filter yet."
                 (sortChange)="onSort($event)" rowLink (rowClick)="view($event)">
        <ng-template #row let-s>
          <td><span class="mono">{{ s.shipmentNumber }}</span></td>
          <td>{{ s.bookingDate }}</td>
          <td>{{ s.fromCity || '—' }}</td>
          <td>{{ s.toCity || '—' }}</td>
          <td>{{ s.receiverName }}</td>
          <td>{{ paymentModeLabel(s.paymentModeId) }}</td>
          <td class="num">{{ s.numberOfPackages ?? '—' }}</td>
          <td><app-shipment-status-badge [status]="s.status" /></td>
        </ng-template>
      </app-table>

      <app-pagination [page]="page()" (pageChange)="onPage($event)" />

      <app-drawer [open]="filterOpen()" title="Advanced filters" subtitle="Narrow the report." (closed)="filterOpen.set(false)">
        <app-shipment-filter mode="booking" [lockBookingBranch]="!!myBranchId" (changed)="onFilter($event)" />
      </app-drawer>
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .page__actions { display:flex; align-items:center; gap:10px; flex-wrap:wrap; }
    .fbadge { display:inline-grid; place-items:center; min-width:18px; height:18px; padding:0 5px; margin-left:2px;
      background:var(--brand-600); color:#fff; border-radius:999px; font:700 14px var(--font-sans); }
    .bar { display:flex; align-items:flex-end; gap:12px; flex-wrap:wrap; margin-bottom:12px; }
    .fld { display:flex; flex-direction:column; gap:4px; }
    .fld__l { font:500 15px var(--font-sans); color:var(--content-muted); }
    .fld__i { min-width:220px; padding:8px 10px; font:400 16px var(--font-sans); border:1px solid var(--surface-border); border-radius:var(--r-field); background:transparent; color:inherit; }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .num { text-align:right; }
  `]
})
export class ShipmentSummaryReport implements OnInit {
  private readonly service = inject(ShipmentService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);

  protected readonly myBranchId = this.auth.user()?.branchId ?? null;

  protected readonly paymentModeOptions = signal<SelectOption[]>([]);
  private readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly loading = signal(true);
  protected readonly exporting = signal(false);
  protected readonly filterOpen = signal(false);
  protected readonly page = signal<Page<Shipment>>(emptyPage<Shipment>());
  protected readonly sort = signal<SortState | null>({ active: 'bookingDate', direction: 'desc' });

  protected readonly columns: TableColumn<Shipment>[] = [
    { key: 'shipmentNumber', header: 'Shipment No.', sortable: true },
    { key: 'bookingDate', header: 'Booking Date', sortable: true },
    { key: 'fromCity', header: 'From City' },
    { key: 'toCity', header: 'To City' },
    { key: 'receiverName', header: 'Receiver' },
    { key: 'paymentModeId', header: 'Payment Mode' },
    { key: 'numberOfPackages', header: 'Qty', align: 'right', width: '70px' },
    { key: 'status', header: 'Status', width: '160px' }
  ];

  protected readonly searchText = signal('');
  protected readonly cityText = signal('');
  private quick: { search?: string; toCity?: string } = {};

  private query: PageQuery = { page: 0, size: 20, sort: 'bookingDate,desc' };
  private readonly filters = signal<ShipmentSearchRequest>({});
  protected readonly activeFilters = computed(() =>
    Object.values(this.filters()).filter((v) => v != null && (!Array.isArray(v) || v.length)).length);

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'Shipment Summary Report' }]);
    this.masters.options('payment-modes').subscribe((o) => this.paymentModeOptions.set(o));
    this.masters.options('branches').subscribe((o) => this.branchOptions.set(o));
    this.load();
  }

  private buildQuery(page: number, size: number): PageQuery {
    const f = this.filters();
    return {
      ...this.query, page, size,
      status: f.status as unknown as string | undefined,
      bookingBranchId: this.myBranchId ?? f.bookingBranchId, deliveryBranchId: f.deliveryBranchId,
      bookingDateFrom: f.bookingDateFrom, bookingDateTo: f.bookingDateTo,
      paymentModeId: f.paymentModeId, parentCustomerId: f.parentCustomerId, ...this.quick
    };
  }

  protected applyQuick(): void {
    this.quick = { search: this.searchText().trim() || undefined, toCity: this.cityText().trim() || undefined };
    this.query = { ...this.query, page: 0 };
    this.load();
  }

  protected clearQuick(): void {
    this.searchText.set(''); this.cityText.set('');
    this.applyQuick();
  }

  private load(): void {
    this.loading.set(true);
    this.service.list(this.buildQuery(this.query.page ?? 0, this.query.size ?? 20)).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  onPage(i: number) { this.query = { ...this.query, page: i }; this.load(); }
  onSort(s: SortState) { this.sort.set(s); this.query = { ...this.query, sort: `${s.active},${s.direction}`, page: 0 }; this.load(); }
  onFilter(f: ShipmentSearchRequest) {
    this.filters.set(f); this.query = { ...this.query, page: 0 }; this.filterOpen.set(false); this.load();
  }

  view(s: Shipment): void { this.router.navigate(['/shipments', s.id]); }

  private branchLabel(id: string): string { return this.branchOptions().find((o) => o.value === id)?.label ?? id; }
  protected paymentModeLabel(id: string | null | undefined): string { return this.paymentModeOptions().find((o) => o.value === id)?.label ?? '—'; }

  /** Exports every page of the current filter (100 per request), not only the visible one. */
  /** Every shipment the filters match (`ALL_ROWS` fetches page by page), as .xlsx. */
  exportExcel(): void {
    this.exporting.set(true);
    this.service.list(this.buildQuery(0, ALL_ROWS)).subscribe({
      next: (p) => { this.download(p.content); this.exporting.set(false); },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Export failed.', err)); }
    });
  }

  private download(rows: Shipment[]): void {
    const q = this.buildQuery(0, ALL_ROWS);
    exportReportXlsx<Shipment>({
      filename: 'shipment-summary-report', title: 'Shipment Summary Report',
      filters: filterLines([
        ['Booked', dateRange(q['bookingDateFrom'] as string, q['bookingDateTo'] as string)],
        ['Booking Branch', q['bookingBranchId'] ? this.branchLabel(q['bookingBranchId'] as string) : undefined],
        ['Delivery Branch', q['deliveryBranchId'] ? this.branchLabel(q['deliveryBranchId'] as string) : undefined],
        ['Status', ((this.filters().status ?? []) as string[]).map(words)],
        ['Payment Mode', q['paymentModeId'] ? this.paymentModeLabel(q['paymentModeId'] as string) : undefined],
        ['Search', q['search']], ['To City', q['toCity']],
        ['Customer', q['parentCustomerId'] ? 'selected customer' : undefined]
      ]),
      columns: [
        { header: 'Shipment No.', value: (r) => r.shipmentNumber },
        { header: 'Booking Date', value: (r) => formatDate(r.bookingDate) },
        { header: 'From City', value: (r) => r.fromCity ?? '' },
        { header: 'To City', value: (r) => r.toCity ?? '' },
        { header: 'Receiver', value: (r) => r.receiverName },
        { header: 'Payment Mode', value: (r) => this.paymentModeLabel(r.paymentModeId) },
        { header: 'Qty', value: (r) => num(r.numberOfPackages), total: true },
        { header: 'Status', value: (r) => words(r.status) }
      ],
      rows
    });
    this.notify.info(`Exported ${rows.length} shipment(s).`);
  }
}
