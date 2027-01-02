import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormControl } from '@angular/forms';
import { catchError, of } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { ALL_ROWS, Page, PageQuery, emptyPage } from '@core/models/page.model';
import { TableColumn, UiTable } from '@shared/components/ui-table/ui-table';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { SelectOption, UiSelect } from '@shared/components/ui-select/ui-select';
import { localIsoDate } from '@shared/utils/date.util';
import { MasterDataService } from '@features/masters/master-data.service';
import { CustomerService } from '@features/customer/customer.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { ShipmentStatusBadge } from '../shipment/components/shipment-status-badge';
import { MIS_HEADERS, MisReportRow, exportMisXlsx, misDate, podRoute } from './mis-report.util';
import { withReason } from '@shared/utils/error-reason.util';

/**
 * MIS Report — one line per shipment booked in the chosen dates, in the owner's own Excel layout
 * (Sr No … View POD). Optional business customer (with its child customers) and, for admins,
 * booking branch; a branch user always gets their own branch. Export Excel writes every filtered
 * row in the sample file's layout, View POD as clickable links to the shipment's POD page.
 */
@Component({
  selector: 'app-mis-report',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, UiTable, UiPagination, UiButton, UiSelect, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">MIS Report</h1>
          <p class="text-caption">{{ page().totalElements }} shipment(s) booked {{ myBranchId ? 'at your branch' : 'across the company' }}.</p></div>
      </header>

      <div class="filters">
        <label class="dfld">Booking date from <input type="date" [value]="from()" (change)="from.set(val($event))" /></label>
        <label class="dfld">To <input type="date" [value]="to()" (change)="to.set(val($event))" /></label>
        <app-select class="pick" [control]="customerCtl" label="Customer" [options]="customerOptions()"
          [allowEmpty]="true" emptyLabel="All customers" placeholder="All customers" />
        @if (!myBranchId) {
          <app-select class="pick" [control]="branchCtl" label="Branch" [options]="branchOptions()"
            [allowEmpty]="true" emptyLabel="All branches" placeholder="All branches" />
        }
        <app-button icon="search" (pressed)="search()">Search</app-button>
        <app-button variant="stroked" icon="download" [loading]="exporting()" (pressed)="exportExcel()">Export Excel</app-button>
      </div>

      <app-table [dense]="true" [columns]="columns" [rows]="page().content" [loading]="loading()"
                 [startIndex]="page().page * page().size"
                 emptyTitle="No shipments" emptyHint="No shipment was booked for this filter.">
        <ng-template #row let-r>
          <td class="nowrap">{{ date(r.bookingDate) }}</td>
          <td><span class="mono">{{ r.awbNo }}</span></td>
          <td>{{ r.consignorName }}</td>
          <td>{{ r.origin }}</td>
          <td>{{ r.consigneeName }}</td>
          <td>{{ r.location }}</td>
          <td>{{ r.manifestLocation }}</td>
          <td class="num">{{ r.qty }}</td>
          <td class="num">{{ r.actualWeight | number: '1.0-3' }}</td>
          <td class="num">{{ r.chargeableWeight | number: '1.0-3' }}</td>
          <td>{{ r.invoiceNo }}</td>
          <td class="num">{{ r.invoiceValue | number: '1.0-2' }}</td>
          <td class="num">{{ r.tat }}</td>
          <td class="nowrap">{{ date(r.deliveryDate) }}</td>
          <td class="nowrap">{{ date(r.edd) }}</td>
          <td><app-shipment-status-badge [status]="r.status" /></td>
          <td>@if (pod(r); as href) { <a class="pod" [href]="href" target="_blank" rel="noopener">View POD</a> }</td>
        </ng-template>
      </app-table>

      <app-pagination [page]="page()" (pageChange)="onPage($event)" />
    </div>
  `,
  styles: [`
    .page__head { display:flex; align-items:flex-start; justify-content:space-between; gap:16px; flex-wrap:wrap; margin-bottom:12px; }
    .filters { display:flex; align-items:center; gap:10px; flex-wrap:wrap; margin-bottom:14px; }
    .pick { min-width:240px; }
    .dfld { display:flex; align-items:center; gap:6px; font:500 16px var(--font-sans); color:var(--content-fg); }
    .dfld input { height:38px; padding:0 10px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    .num { text-align:right; white-space:nowrap; }
    .nowrap { white-space:nowrap; }
    .pod { color:var(--brand-600); font-weight:600; text-decoration:underline; white-space:nowrap; }
  `]
})
export class MisReport implements OnInit {
  private readonly api = inject(ApiService);
  private readonly masters = inject(MasterDataService);
  private readonly customers = inject(CustomerService);
  private readonly companyProfile = inject(CompanyProfileService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly auth = inject(AuthService);

  protected readonly myBranchId = this.auth.user()?.branchId ?? null;

  protected readonly branchOptions = signal<SelectOption[]>([]);
  protected readonly customerOptions = signal<SelectOption[]>([]);
  private readonly customerNames = new Map<string, string>();
  private companyName: string | null = null;

  protected readonly loading = signal(true);
  protected readonly exporting = signal(false);
  protected readonly page = signal<Page<MisReportRow>>(emptyPage<MisReportRow>());

  private readonly today = new Date();
  protected readonly from = signal(localIsoDate(new Date(this.today.getFullYear(), this.today.getMonth(), 1)));
  protected readonly to = signal(localIsoDate(this.today));
  protected readonly customerCtl = new FormControl<string | null>(null);
  protected readonly branchCtl = new FormControl<string | null>(null);

  /** The table adds its own "#" (Sr No) column first. */
  protected readonly columns: TableColumn<MisReportRow>[] = ([
    'bookingDate', 'awbNo', 'consignorName', 'origin', 'consigneeName', 'location', 'manifestLocation', 'qty',
    'actualWeight', 'chargeableWeight', 'invoiceNo', 'invoiceValue', 'tat', 'deliveryDate', 'edd', 'status', 'pod'
  ] as const).map((key, i) => ({
    key, header: MIS_HEADERS[i + 1],
    ...(['qty', 'actualWeight', 'chargeableWeight', 'invoiceValue', 'tat'].includes(key) ? { align: 'right' as const } : {})
  }));

  /** Filters as last searched — paging and export use these, not half-edited inputs. */
  private applied: PageQuery = {};
  private query: PageQuery = { page: 0, size: 20 };

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'MIS Report' }, { label: 'MIS Report' }]);
    if (!this.myBranchId) { this.masters.options('branches').subscribe((o) => this.branchOptions.set(o)); }
    this.customers.businessCustomers(true).pipe(catchError(() => of([]))).subscribe((rows) => {
      rows.forEach((c) => this.customerNames.set(c.id, c.displayName));
      this.customerOptions.set(rows.map((c) => ({ value: c.id, label: `${c.displayName} (${c.customerCode})` })));
    });
    this.companyProfile.get().pipe(catchError(() => of(null)))
      .subscribe((c) => this.companyName = c?.companyName ?? null);
    this.search();
  }

  search(): void {
    if (!this.from() || !this.to()) { this.notify.error('Choose both booking dates.'); return; }
    this.applied = {
      bookedFrom: this.from(), bookedTo: this.to(),
      businessCustomerId: this.customerCtl.value || undefined,
      branchId: this.myBranchId ? undefined : this.branchCtl.value || undefined
    };
    this.query = { ...this.query, page: 0 };
    this.load();
  }

  private load(): void {
    this.loading.set(true);
    this.api.page<MisReportRow>(API.misReport, { ...this.applied, ...this.query }).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  onPage(i: number) { this.query = { ...this.query, page: i }; this.load(); }

  protected val(e: Event): string { return (e.target as HTMLInputElement).value; }
  protected date = misDate;
  protected pod = podRoute;

  /** Every row the last search matched (`ALL_ROWS` fetches page by page), as the sample .xlsx. */
  exportExcel(): void {
    this.exporting.set(true);
    this.api.page<MisReportRow>(API.misReport, { ...this.applied, page: 0, size: ALL_ROWS }).subscribe({
      next: (p) => {
        const customerId = this.applied['businessCustomerId'] as string | undefined;
        exportMisXlsx(p.content, this.companyName, customerId ? this.customerNames.get(customerId) ?? null : null,
          window.location.origin);
        this.exporting.set(false);
        this.notify.info(`Exported ${p.content.length} shipment(s).`);
      },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Export failed.', err)); }
    });
  }
}
