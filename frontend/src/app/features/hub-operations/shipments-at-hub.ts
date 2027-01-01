import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { Subscription } from 'rxjs';
import { DatePipe } from '@angular/common';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { Page, PageQuery, emptyPage } from '@core/models/page.model';
import { Shipment, ShipmentStatus } from '@core/models/shipment.model';
import { UiTable, TableColumn, SortState } from '@shared/components/ui-table/ui-table';
import { ScrollEndDirective } from '@shared/directives/scroll-end.directive';
import { UiSearch } from '@shared/components/ui-search/ui-search';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ShipmentStatusBadge } from '@features/shipment/components/shipment-status-badge';
import { ShipmentService } from '@features/shipment/shipment.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { branchLabel } from '@shared/utils/branch-label.util';

const STATUS_OPTIONS: SelectOption[] = [
  { value: 'DISPATCHED', label: 'Dispatched (en route)' },
  { value: 'READY_FOR_MANIFEST', label: 'Arrived, not yet sorted' },
  { value: 'MANIFEST_CREATED', label: 'On a Manifest Creation, ready to dispatch' },
  { value: 'IN_SCAN', label: 'Received (final destination)' }
];

/**
 * Shipments At Hub — every shipment currently at, or currently headed to, the
 * signed-in user's hub. Filters: AWB, destination, booking branch, status, date,
 * shipment type. Reuses `ShipmentService.list` (`GET /shipments`) filtered by
 * `currentLocationId`/`nextLocationId` — no new backend endpoint.
 */
@Component({
  selector: 'app-shipments-at-hub',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, DatePipe, UiTable, ScrollEndDirective, UiSearch, UiButton, UiSelect, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Shipments At Hub</h1>
          <p class="text-caption">{{ page().totalElements }} shipment(s) at or inbound to {{ acting.canAct() ? 'the hub' : 'your hub' }}.</p></div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
        </div>
      </header>

      <div class="filters">
        <app-search placeholder="Shipment no.…" (changed)="onSearch($event)" />
        <app-select class="from" [control]="fromBranchControl" label="From branch" [options]="fromOptions()"
                    placeholder="All branches" [allowEmpty]="true" emptyLabel="All branches" />
        <app-select [control]="statusControl" label="Status" [options]="statusOptions" placeholder="Any status…" [allowEmpty]="true" emptyLabel="Any status" />
        <label class="dfld">Date <input type="date" [value]="date()" (change)="onDate($event)" /></label>
      </div>

      <app-table [columns]="columns" [rows]="rows()" [loading]="loading()" [sort]="sort()"
                 [startIndex]="0"
                 [emptyTitle]="myBranchId ? 'Nothing here' : 'No hub selected'"
                 [emptyHint]="myBranchId ? 'No shipment matches these filters.' : acting.canAct() ? 'Pick a branch or hub above.' : 'No hub assigned — ask an admin.'" (sortChange)="onSort($event)" idKey="id">
        <ng-template #row let-s>
          <td><div class="cs">{{ s.shipmentNumber }}</div></td>
          <td>{{ branchNames().get(s.bookingBranchId) || '—' }}</td>
          <td>{{ s.fromCity || '—' }}</td>
          <td>{{ s.toCity || '—' }}</td>
          <td>{{ s.currentLocationId ? (branchNames().get(s.currentLocationId) || '—') : '—' }}</td>
          <td>{{ s.nextLocationId ? (branchNames().get(s.nextLocationId) || '—') : '—' }}</td>
          <td class="tbl--right">{{ s.numberOfPackages ?? '—' }}</td>
          <td class="tbl--right">{{ s.chargeableWeight }} kg</td>
          <td><app-shipment-status-badge [status]="s.status" /></td>
          <td>{{ s.receivedAt ? (s.receivedAt | date: 'dd MMM, HH:mm') : '—' }}</td>
          <td class="acts">
            @if (s.status === 'READY_FOR_MANIFEST') {
              <app-button variant="stroked" (pressed)="goLoadingSheet()">Manifest Creation</app-button>
              <app-button variant="stroked" (pressed)="goDrs()">DRS</app-button>
            }
          </td>
        </ng-template>
      </app-table>
      @if (rows().length < page().totalElements) {
        <!-- Re-created after each page so it fires again if it is still on screen. -->
        @for (k of [rows().length]; track k) { <div class="end" (appScrollEnd)="showMore()"></div> }
        <div class="more">
          <span class="text-caption">Showing {{ rows().length }} of {{ page().totalElements }}</span>
          <app-button variant="stroked" icon="expand_more" [loading]="loadingMore()" (pressed)="showMore()">Show more</app-button>
        </div>
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; gap:12px; flex-wrap:wrap; }
    .head-actions { display:flex; align-items:flex-end; gap:8px; flex-wrap:wrap; }
    .filters { display:flex; gap:12px; align-items:flex-end; flex-wrap:wrap; margin-bottom:12px; }
    .dfld { display:flex; flex-direction:column; gap:4px; font:500 16px var(--font-sans); }
    .dfld input { padding:8px 10px; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .cs { font:600 17px var(--font-sans); }
    .tbl--right { text-align:right; }
    .acts { display:flex; gap:6px; }
    .from { min-width:240px; }
    .end { height:1px; }
    .more { display:flex; flex-direction:column; align-items:center; gap:8px; padding:16px 0; }
  `]
})
export class ShipmentsAtHub implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  protected readonly acting = inject(ActingBranchService);
  private readonly router = inject(Router);
  private readonly shipmentService = inject(ShipmentService);
  private readonly masterData = inject(MasterDataService);

  /** The user's own branch, or the one a user without a branch picked to act as. */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  private loadSub?: Subscription;
  readonly loading = signal(true);
  readonly page = signal<Page<Shipment>>(emptyPage());
  /** Every row loaded so far: the first 20, then 20 more each time the list is scrolled to its end. */
  readonly rows = signal<Shipment[]>([]);
  readonly loadingMore = signal(false);
  private readonly branches = signal<{ id: string; branchName: string; branchCode: string; branchType?: string | null }[]>([]);
  /** Narrows the list to shipments booked at one branch (server-side). */
  readonly fromBranchControl = new FormControl<string | null>(null);
  /** Every branch but the hub itself. */
  readonly fromOptions = computed((): SelectOption[] => {
    const me = this.acting.effectiveId();
    return this.branches().filter((b) => b.id !== me)
      .map((b) => ({ value: b.id, label: branchLabel({ ...b, branchUserName: null }) }));
  });
  readonly sort = signal<SortState | null>(null);
  readonly branchNames = signal<Map<string, string>>(new Map());
  readonly date = signal('');
  readonly statusControl = new FormControl<string | null>(null);
  readonly statusOptions = STATUS_OPTIONS;

  private query: PageQuery = { page: 0, size: 20 };

  readonly columns: TableColumn<Shipment>[] = [
    { key: 'shipmentNumber', header: 'Shipment No.' },
    { key: 'bookingBranchId', header: 'Booking Branch' },
    { key: 'fromCity', header: 'Origin' },
    { key: 'toCity', header: 'Destination' },
    { key: 'currentLocationId', header: 'Current Hub' },
    { key: 'nextLocationId', header: 'Next Destination' },
    { key: 'numberOfPackages', header: 'Qty', align: 'right', width: '70px' },
    { key: 'chargeableWeight', header: 'Weight', width: '90px' },
    { key: 'status', header: 'Status', width: '160px' },
    { key: 'receivedAt', header: 'Received', width: '140px' },
    { key: 'actions', header: 'Next', width: '220px' }
  ];

  constructor() {
    effect(() => {
      this.acting.effectiveId();
      untracked(() => { this.query = { ...this.query, page: 0 }; this.load(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Shipments At Hub' }]);
    this.masterData.branchDirectory().subscribe((list) => {
      this.branches.set(list);
      this.branchNames.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`])));
    });
    this.fromBranchControl.valueChanges.subscribe((v) => {
      this.query = { ...this.query, bookingBranchId: v || undefined, page: 0 };
      this.load();
    });
    this.statusControl.valueChanges.subscribe((v) => {
      this.query = { ...this.query, status: v ?? undefined, page: 0 };
      this.load();
    });
  }

  /** Loads the query's page: page 0 replaces the list, a later page is added to its end. */
  load(): void {
    this.loadSub?.unsubscribe();
    if (!this.myBranchId) { this.page.set(emptyPage()); this.rows.set([]); this.loading.set(false); return; }
    const more = (this.query.page ?? 0) > 0;
    (more ? this.loadingMore : this.loading).set(true);
    this.loadSub = this.shipmentService.list({ ...this.query, currentLocationId: this.myBranchId }).subscribe({
      next: (p) => {
        this.page.set(p);
        this.rows.update((r) => more ? [...r, ...p.content] : p.content);
        this.loading.set(false); this.loadingMore.set(false);
      },
      error: () => { this.loading.set(false); this.loadingMore.set(false); }
    });
  }

  /** Loads the next 20, unless they are loading already or every row is shown. */
  showMore(): void {
    if (this.loading() || this.loadingMore() || this.rows().length >= this.page().totalElements) return;
    this.query = { ...this.query, page: (this.query.page ?? 0) + 1 };
    this.load();
  }

  protected goLoadingSheet(): void { this.router.navigate(['/hub-operations/load-sheet']); }

  protected goDrs(): void { this.router.navigate(['/movement/out-for-delivery']); }

  onSearch(t: string): void {
    this.query = { ...this.query, search: t || undefined, page: 0 };
    this.load();
  }

  onDate(event: Event): void {
    const v = (event.target as HTMLInputElement).value;
    this.date.set(v);
    this.query = { ...this.query, bookingDateFrom: v || undefined, bookingDateTo: v || undefined, page: 0 };
    this.load();
  }

  onSort(s: SortState): void {
    this.sort.set(s);
    this.query = { ...this.query, sort: `${s.active},${s.direction}`, page: 0 };
    this.load();
  }
}
