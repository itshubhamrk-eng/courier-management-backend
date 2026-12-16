import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { forkJoin } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { CustomerRate, PricingZone } from '@core/models/pricing-zone.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiTable, TableColumn } from '@shared/components/ui-table/ui-table';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { clientPage } from '@shared/utils/client-page.util';
import { BusinessCustomerService } from './business-customer.service';
import { CopyRatesDialog } from './copy-rates-dialog';
import { customerLabel } from '@shared/utils/customer-label';

/** One list row: a zone and, if it has one, its rate card. */
interface RateRow { zone: PricingZone; rate?: CustomerRate; }

/**
 * Customer rates, one row per pricing zone — rates are configured independently for each
 * zone, so a zone with no rate card yet shows as "Not set" with a Set rate action.
 */
@Component({
  selector: 'app-customer-rate-list',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, UiButton, UiSelect, UiTable, StatusBadge, UiPagination],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Customer Rates</h1>
          <p class="text-caption">Per-kg slab rates and charges for each customer pricing zone — {{ rows().length }} zone(s).</p></div>
        @if (canCopy()) {
          <app-button variant="stroked" icon="content_copy" (pressed)="copyRates()">Copy rates from…</app-button>
        }
      </header>

      <div class="filters">
        <app-select [control]="customerCtl" label="Customer" [options]="customerOpts()" [allowEmpty]="true" emptyLabel="All customers" placeholder="All customers" />
      </div>

      <app-table [columns]="columns" [rows]="pageRows().content" [loading]="loading()" [startIndex]="pageIndex() * pageSize"
                 emptyTitle="No pricing zones" emptyHint="Create a pricing zone first, then set its rates here."
                 rowLink (rowClick)="open($event)">
        <ng-template #row let-r>
          <td>{{ r.zone.customerName || '—' }}</td>
          <td><strong>{{ r.zone.zoneName }}</strong></td>
          <td>{{ r.rate ? r.rate.slabs.length + ' slab(s)' : '—' }}</td>
          <td>{{ r.rate ? (lowest(r.rate) + ' – ' + highest(r.rate) + ' /kg') : '—' }}</td>
          <td>{{ r.rate ? (r.rate.minChargeableWeight + ' kg') : '—' }}</td>
          <td>
            @if (r.rate) { <app-status-badge [value]="r.rate.status" [label]="r.rate.status === 'ACTIVE' ? 'Active' : 'Inactive'" /> }
            @else { <span class="muted">Not set</span> }
          </td>
          <td class="col-actions" (click)="$event.stopPropagation()">
            <app-button variant="stroked" [icon]="r.rate ? 'edit' : 'add'" (pressed)="open(r)">{{ r.rate ? (canWrite() ? 'Edit' : 'View') : 'Set rate' }}</app-button>
          </td>
        </ng-template>
      </app-table>
      @if (!loading() && rows().length) {
        <app-pagination [page]="pageRows()" (pageChange)="pageIndex.set($event)" />
      }
    </div>
  `,
  styles: [`
    .filters { display:grid; grid-template-columns:minmax(0,320px); gap:16px; margin:0 0 16px; }
    .muted { color:var(--content-muted); font:500 16px var(--font-sans); }
    .col-actions { text-align:right; width:140px; }
  `]
})
export class CustomerRateList implements OnInit {
  private readonly service = inject(BusinessCustomerService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly perms = inject(PermissionService);
  private readonly router = inject(Router);
  private readonly dialog = inject(MatDialog);

  protected readonly customerCtl = new FormControl<string>('', { nonNullable: true });
  protected readonly customerOpts = signal<SelectOption[]>([]);
  protected readonly rows = signal<RateRow[]>([]);
  protected readonly loading = signal(true);

  /** The zones and rates come back whole (one call each), so paging is done here, 20 a page. */
  protected readonly pageSize = 20;
  protected readonly pageIndex = signal(0);
  protected readonly pageRows = computed(() => clientPage(this.rows(), this.pageIndex(), this.pageSize));
  protected readonly canWrite = computed(() => this.perms.canAccess({ roles: [AppRole.COMPANY_ADMIN], permissions: ['CUSTOMER_RATE_UPDATE'] }));

  /** Mirrors the backend: a copy creates zones and saves/deactivates rates, so all three grants are needed. */
  protected readonly canCopy = computed(() => ['PRICING_ZONE_CREATE', 'CUSTOMER_RATE_CREATE', 'CUSTOMER_RATE_UPDATE']
    .every((p) => this.perms.canAccess({ roles: [AppRole.COMPANY_ADMIN], permissions: [p] })));

  protected readonly columns: TableColumn<RateRow>[] = [
    { key: 'customer', header: 'Customer' },
    { key: 'zone', header: 'Zone' },
    { key: 'slabs', header: 'Weight Slabs' },
    { key: 'range', header: 'Rate Range' },
    { key: 'minWt', header: 'Min Chargeable' },
    { key: 'status', header: 'Status', width: '120px' },
    { key: 'actions', header: '', width: '140px', align: 'right' }
  ];

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'TBB Customer' }, { label: 'Rate' }]);
    this.service.businessCustomers().subscribe((p) =>
      this.customerOpts.set(p.content.map((c) => ({ value: c.id, label: customerLabel(c) }))));
    this.customerCtl.valueChanges.subscribe(() => { this.pageIndex.set(0); this.load(); });
    this.load();
  }

  private load(): void {
    this.loading.set(true);
    const customerId = this.customerCtl.value || undefined;
    forkJoin({ zones: this.service.zones({ customerId }), rates: this.service.rates(customerId) }).subscribe({
      next: ({ zones, rates }) => {
        const byZone = new Map((rates ?? []).map((r) => [r.zoneId, r]));
        this.rows.set((zones ?? []).map((zone) => ({ zone, rate: byZone.get(zone.id) })));
        this.loading.set(false);
      },
      error: () => this.loading.set(false)
    });
  }

  protected lowest(r: CustomerRate): number { return Math.min(...r.slabs.map((s) => s.ratePerKg)); }
  protected highest(r: CustomerRate): number { return Math.max(...r.slabs.map((s) => s.ratePerKg)); }
  /** The customer filter, when set, is the pre-filled copy target. */
  protected copyRates(): void {
    this.dialog.open(CopyRatesDialog, { data: { targetCustomerId: this.customerCtl.value || undefined } })
      .afterClosed().subscribe((copied) => { if (copied) this.load(); });
  }
  protected open(row: RateRow): void { this.router.navigate(['/business-customer/rates', row.zone.id]); }
}
