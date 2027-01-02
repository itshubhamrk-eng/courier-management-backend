import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { FormControl } from '@angular/forms';
import { RouterLink } from '@angular/router';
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
import { XlsxCell, downloadXlsx } from '@shared/utils/xlsx-export.util';
import { MasterDataService } from '@features/masters/master-data.service';
import { CustomerService } from '@features/customer/customer.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { misDate } from './mis-report.util';
import { withReason } from '@shared/utils/error-reason.util';

/** One line of GET /api/v1/reports/rate-not-setup. `bookingDate` is a `yyyy-MM-dd` India day. */
export interface RateNotSetupRow {
  shipmentId: string;
  bookingDate: string | null;
  awbNo: string | null;
  customerName: string | null;
  fromBranch: string | null;
  fromDistrict: string | null;
  toDistrict: string | null;
  toPincode: string | null;
  pieces: number | null;
  chargeableWeight: number | null;
  bookingBranchName: string | null;
  rateNotSetSince: string | null;
  daysPending: number | null;
}

export const RATE_NOT_SETUP_HEADERS = ['Sr No', 'Booking Date', 'Shipment No.', 'Customer', 'From', 'From District',
  'To District', 'To Pincode', 'Pieces', 'Chargeable Weight', 'Booked By Branch', 'Days Pending'];

const pad = (n: number) => String(n).padStart(2, '0');

/** `<Company> - Rate Not Setup - <yyyy-MM-dd_HH-mm-ss>.xlsx`. */
export function rateNotSetupFileName(company: string | null | undefined, at = new Date()): string {
  const head = (company ?? '').replace(/[\\/:*?"<>|]+/g, ' ').replace(/\s+/g, ' ').trim();
  const stamp = `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}_`
    + `${pad(at.getHours())}-${pad(at.getMinutes())}-${pad(at.getSeconds())}`;
  return `${head ? head + ' - ' : ''}Rate Not Setup - ${stamp}.xlsx`;
}

const n = (v: number | null | undefined): XlsxCell => (v === null || v === undefined ? '' : Number(v));

/**
 * Rate Not Setup — TBB shipments booked while their customer had no rate on the lane. The server
 * stored zero charges and prices each one by itself once the rate is added, when it drops off
 * this list. Filters as the MIS Report; Export Excel writes every filtered row.
 */
@Component({
  selector: 'app-rate-not-setup-report',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, RouterLink, UiTable, UiPagination, UiButton, UiSelect],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Rate Not Setup</h1>
          <p class="text-caption">{{ page().totalElements }} TBB shipment(s) booked without a rate
            {{ myBranchId ? 'at your branch' : 'across the company' }} — each is priced automatically once its rate is added.</p></div>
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
                 emptyTitle="No shipments" emptyHint="Every TBB shipment booked for this filter has its rate.">
        <ng-template #row let-r>
          <td class="nowrap">{{ date(r.bookingDate) }}</td>
          <td><a class="awb" [routerLink]="['/shipments', r.shipmentId]">{{ r.awbNo }}</a></td>
          <td>{{ r.customerName }}</td>
          <td>{{ r.fromBranch }}</td>
          <td>{{ r.fromDistrict }}</td>
          <td>{{ r.toDistrict }}</td>
          <td>{{ r.toPincode }}</td>
          <td class="num">{{ r.pieces }}</td>
          <td class="num">{{ r.chargeableWeight | number: '1.0-3' }}</td>
          <td>{{ r.bookingBranchName }}</td>
          <td class="num">{{ r.daysPending }}</td>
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
    .awb { font:600 16px var(--font-mono, ui-monospace); color:var(--brand-600); text-decoration:underline; white-space:nowrap; }
    .num { text-align:right; white-space:nowrap; }
    .nowrap { white-space:nowrap; }
  `]
})
export class RateNotSetupReport implements OnInit {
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
  private companyName: string | null = null;

  protected readonly loading = signal(true);
  protected readonly exporting = signal(false);
  protected readonly page = signal<Page<RateNotSetupRow>>(emptyPage<RateNotSetupRow>());

  private readonly today = new Date();
  protected readonly from = signal(localIsoDate(new Date(this.today.getFullYear(), this.today.getMonth(), 1)));
  protected readonly to = signal(localIsoDate(this.today));
  protected readonly customerCtl = new FormControl<string | null>(null);
  protected readonly branchCtl = new FormControl<string | null>(null);

  /** The table adds its own "#" (Sr No) column first. */
  protected readonly columns: TableColumn<RateNotSetupRow>[] = ([
    'bookingDate', 'awbNo', 'customerName', 'fromBranch', 'fromDistrict', 'toDistrict', 'toPincode', 'pieces',
    'chargeableWeight', 'bookingBranchName', 'daysPending'
  ] as const).map((key, i) => ({
    key, header: RATE_NOT_SETUP_HEADERS[i + 1],
    ...(['pieces', 'chargeableWeight', 'daysPending'].includes(key) ? { align: 'right' as const } : {})
  }));

  /** Filters as last searched — paging and export use these, not half-edited inputs. */
  private applied: PageQuery = {};
  private query: PageQuery = { page: 0, size: 20 };

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Reports' }, { label: 'Rate Not Setup' }]);
    if (!this.myBranchId) { this.masters.options('branches').subscribe((o) => this.branchOptions.set(o)); }
    this.customers.businessCustomers(true).pipe(catchError(() => of([]))).subscribe((rows) =>
      this.customerOptions.set(rows.map((c) => ({ value: c.id, label: `${c.displayName} (${c.customerCode})` }))));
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
    this.api.page<RateNotSetupRow>(API.rateNotSetupReport, { ...this.applied, ...this.query }).subscribe({
      next: (p) => { this.page.set(p); this.loading.set(false); },
      error: () => this.loading.set(false)
    });
  }

  onPage(i: number) { this.query = { ...this.query, page: i }; this.load(); }

  protected val(e: Event): string { return (e.target as HTMLInputElement).value; }
  protected date = misDate;

  /** Every row the last search matched (`ALL_ROWS` fetches page by page), never one page. */
  exportExcel(): void {
    this.exporting.set(true);
    this.api.page<RateNotSetupRow>(API.rateNotSetupReport, { ...this.applied, page: 0, size: ALL_ROWS }).subscribe({
      next: (p) => {
        const rows: XlsxCell[][] = p.content.map((r, i) => [i + 1, misDate(r.bookingDate), r.awbNo ?? '',
          r.customerName ?? '', r.fromBranch ?? '', r.fromDistrict ?? '', r.toDistrict ?? '', r.toPincode ?? '',
          n(r.pieces), n(r.chargeableWeight), r.bookingBranchName ?? '', n(r.daysPending)]);
        downloadXlsx(rateNotSetupFileName(this.companyName), [{ name: 'Rate Not Setup', header: RATE_NOT_SETUP_HEADERS, rows }]);
        this.exporting.set(false);
        this.notify.info(`Exported ${p.content.length} shipment(s).`);
      },
      error: (err: unknown) => { this.exporting.set(false); this.notify.error(withReason('Export failed.', err)); }
    });
  }
}
