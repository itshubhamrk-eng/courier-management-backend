import { FormControl } from '@angular/forms';
import { dateRange, exportReportXlsx, filterLines, formatDateTime, num } from '@shared/utils/report-export.util';
import { ParentCustomerPicker } from '@shared/components/parent-customer-picker/parent-customer-picker';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { ALL_ROWS, Page, PageQuery, emptyPage } from '@core/models/page.model';
import { TableColumn, UiTable } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { MasterDataService } from '@features/masters/master-data.service';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { ShortShipmentRow, ShortStatusFilter, packagesText, shortStatus } from './short-shipment.util';
import { withReason } from '@shared/utils/error-reason.util';

/**
 * Short Shipment Report — every shipment left short at a manifest In Scan (not all its package
 * stickers scanned, or ticked "not physically available"), with whether it was received later.
 * Rows come from the shortage records In Scan writes; older shortages were backfilled from their
 * auto-raised tickets. A branch user sees only their own branch; admins pick a branch or see all.
 */
@Component({
  selector: 'app-short-shipment-report',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, UiTable, UiPagination, UiButton, ParentCustomerPicker],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Short Shipment Report</h1>
          <p class="text-caption">{{ page().totalElements }} short shipment(s) {{ myBranchId ? 'at your branch' : 'across the company' }}.</p></div>
        <div class="page__actions">
          <label class="dfld">From <input type="date" [value]="from()" (change)="onFrom($event)" /></label>
          <label class="dfld">To <input type="date" [value]="to()" (change)="onTo($event)" /></label>
          @if (!myBranchId) {
            <label class="dfld">Branch
              <select (change)="onBranch($event)">
                <option value="">All branches</option>
                @for (b of branchOptions(); track b.value) { <option [value]="b.value">{{ b.label }}</option> }
              </select>
            </label>
          }
          <app-parent-customer-picker class="pcp" [control]="parentCtl" />
          <label class="dfld">Status
            <select (change)="onStatus($event)">
              <option value="ALL">All</option>
              <option value="OPEN">Pending</option>
              <option value="RECEIVED">Received later</option>
            </select>
          </label>
          <app-button variant="stroked" icon="download" [loading]="exporting()" (pressed)="exportExcel()">Export Excel</app-button>
        </div>
      </header>

      <app-table [columns]="columns" [rows]="page().content" [loading]="loading()"
                 [startIndex]="page().page * page().size"
                 emptyTitle="No short shipments" emptyHint="No shipment was received short in this range."
                 rowLink (rowClick)="view($event)">
        <ng-template #row let-r>
          <td>{{ r.reportedAt | date: 'dd MMM yyyy, HH:mm' }}</td>
          <td><span class="mono">{{ r.manifestNumber ?? '—' }}</span></td>
          <td>{{ branchLabel(r.fromBranchId ?? r.bookingBranchId) }}</td>
          <td>{{ branchLabel(r.receivingBranchId) }}</td>
          <td><span class="mono">{{ r.shipmentNumber ?? '—' }}</span></td>
          <td class="num">{{ packages(r) }}</td>
          <td><span class="mono">{{ r.ticketNumber ?? '—' }}</span></td>
          <td>
            <span class="chip" [class.chip--ok]="r.receivedAt">{{ statusOf(r) }}</span>
            @if (r.receivedAt) { <span class="when">{{ r.receivedAt | date: 'dd MMM, HH:mm' }}</span> }
          </td>
        </ng-template>
      </app-table>

      <app-pagination [page]="page()" (pageChange)="onPage($event)" />
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .page__actions { display:flex; align-items:center; gap:10px; flex-wrap:wrap; }
    .pcp { min-width:240px; }
    .dfld { display:flex; align-items:center; gap:6px; font:500 16px var(--font-sans); color:var(--content-fg); }
    .dfld input, .dfld select { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .awb { color:var(--brand-600); }
    .num { text-align:right; }
    .chip { display:inline-block; padding:2px 10px; border-radius:999px; font:600 14px var(--font-sans);
      background:var(--warning-50, #fff4e5); color:var(--warning-700, #8a4b00); }
    .chip--ok { background:var(--success-50, #e8f6ee); color:var(--success-700, #146c3c); }
    .when { margin-left:6px; font:400 14px var(--font-sans); color:var(--content-muted); }
  `]
})
export class ShortShipmentReport implements OnInit {
  private readonly api = inject(ApiService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);

  protected readonly myBranchId = this.auth.user()?.branchId ?? null;

  protected readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly loading = signal(true);
  protected readonly exporting = signal(false);
  protected readonly page = signal<Page<ShortShipmentRow>>(emptyPage<ShortShipmentRow>());
  protected readonly from = signal('');
  protected readonly to = signal('');
  private readonly branchId = signal('');
  private readonly status = signal<ShortStatusFilter>('ALL');

  protected readonly columns: TableColumn<ShortShipmentRow>[] = [
    { key: 'reportedAt', header: 'Received Short On' },
    { key: 'manifestNumber', header: 'Manifest' },
    { key: 'fromBranchId', header: 'From Branch' },
    { key: 'receivingBranchId', header: 'Receiving Branch' },
    { key: 'shipmentNumber', header: 'Shipment No.' },
    { key: 'packagesScanned', header: 'Packages Scanned', align: 'right' },
    { key: 'ticketNumber', header: 'Ticket' },
    { key: 'receivedAt', header: 'Status', width: '190px' }
  ];

  private query: PageQuery = { page: 0, size: 20 };
  /** Parent customer filter: that customer and its child customers. */
  protected readonly parentCtl = new FormControl<string | null>(null);

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'Short Shipment Report' }]);
    this.masters.options('branches').subscribe((o) => this.branchOptions.set(o));
    this.parentCtl.valueChanges.subscribe(() => this.refilter());
    this.load();
  }

  private buildQuery(size?: number): PageQuery {
    return {
      ...this.query, ...(size ? { size, page: 0 } : {}),
      from: this.from() || undefined, to: this.to() || undefined,
      status: this.status(), branchId: this.branchId() || undefined,
      parentCustomerId: ParentCustomerPicker.filterValue(this.parentCtl.value)
    };
  }

  private load(): void {
    this.loading.set(true);
    this.api.page<ShortShipmentRow>(API.shortShipmentReport, this.buildQuery()).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  private refilter(): void { this.query = { ...this.query, page: 0 }; this.load(); }

  onFrom(e: Event): void { this.from.set((e.target as HTMLInputElement).value); this.refilter(); }
  onTo(e: Event): void { this.to.set((e.target as HTMLInputElement).value); this.refilter(); }
  onBranch(e: Event): void { this.branchId.set((e.target as HTMLSelectElement).value); this.refilter(); }
  onStatus(e: Event): void { this.status.set((e.target as HTMLSelectElement).value as ShortStatusFilter); this.refilter(); }
  onPage(i: number) { this.query = { ...this.query, page: i }; this.load(); }

  view(r: ShortShipmentRow): void { this.router.navigate(['/shipments', r.shipmentId]); }

  protected packages = packagesText;
  protected statusOf(r: ShortShipmentRow): string { return shortStatus(r); }

  protected branchLabel(id: string | null | undefined): string { return this.branchOptions().find((o) => o.value === id)?.label ?? '—'; }

  exportExcel(): void {
    this.exporting.set(true);
    this.api.page<ShortShipmentRow>(API.shortShipmentReport, this.buildQuery(ALL_ROWS)).subscribe({
      next: (p) => { this.download(p.content); this.exporting.set(false); },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Export failed.', err)); }
    });
  }

  private download(rows: ShortShipmentRow[]): void {
    exportReportXlsx<ShortShipmentRow>({
      filename: 'short-shipment-report', title: 'Short Shipment Report',
      filters: filterLines([
        ['Received short', dateRange(this.from(), this.to())],
        ['Status', this.status() === 'ALL' ? undefined : this.status()],
        ['Branch', this.branchId() ? this.branchLabel(this.branchId()) : undefined],
        ['Customer', ParentCustomerPicker.filterValue(this.parentCtl.value) ? 'selected customer' : undefined]
      ]),
      columns: [
        { header: 'Received Short On', value: (r) => formatDateTime(r.reportedAt) },
        { header: 'Manifest', value: (r) => r.manifestNumber ?? '' },
        { header: 'From Branch', value: (r) => this.branchLabel(r.fromBranchId ?? r.bookingBranchId) },
        { header: 'Receiving Branch', value: (r) => this.branchLabel(r.receivingBranchId) },
        { header: 'Shipment No.', value: (r) => r.shipmentNumber ?? '' },
        { header: 'Packages Scanned', value: (r) => num(r.packagesScanned), total: true },
        { header: 'Packages Total', value: (r) => num(r.packagesTotal), total: true },
        { header: 'Ticket', value: (r) => r.ticketNumber ?? '' },
        { header: 'Status', value: (r) => shortStatus(r) },
        { header: 'Received At', value: (r) => formatDateTime(r.receivedAt) }
      ],
      rows
    });
    this.notify.info(`Exported ${rows.length} short shipment(s).`);
  }
}
