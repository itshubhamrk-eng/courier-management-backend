import { ChangeDetectionStrategy, Component, OnInit, effect, inject, signal, untracked } from '@angular/core';
import { Subscription } from 'rxjs';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { StatisticCard } from '@shared/components/statistic-card/statistic-card';
import { TrackBox } from '@features/shipment-movement/components/track-box';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { Manifest, Shipment } from '@core/models/shipment.model';
import { HubOperationsService } from './hub-operations.service';
import { HubDashboardStats } from './hub-operations.model';
import { branchLabel } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';

const isoDate = (d: Date): string =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/**
 * Hub Dashboard — the nine figures `HubOperationsService.dashboard()` returns, plus the
 * quick actions the spec asks for (In Scan / Sort / Create Manifest Creation / Out Scan /
 * Dispatch / Exceptions), and a Track Shipment box that opens each result in a new tab.
 * Scoped to the signed-in user's own hub branch, the same
 * "no picker, my own branch" pattern every other Hub Operations screen uses.
 */
@Component({
  selector: 'app-hub-dashboard',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ActAsBranch, UiCard, UiButton, StatisticCard, TrackBox],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Hub Dashboard</h1><p class="text-caption">Today's figures for {{ acting.canAct() ? 'the hub' : 'your hub' }}.</p></div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
        </div>
      </header>

      <app-card title="Track Shipment" subtitle="Each shipment opens in a new tab — this box stays here for the next one.">
        <app-track-box [showPrint]="false" [openInNewTab]="true" />
      </app-card>

      @if (!myBranchId) {
        <app-card><p class="empty">{{ acting.canAct() ? 'Pick a branch or hub above.' : 'No hub assigned — ask an admin.' }}</p></app-card>
      } @else {
        <div class="grid">
          <app-statistic-card label="Today's Bookings" icon="add_box" tone="brand" [value]="todayBookings()" [loading]="bookingsLoading()" />
          <app-statistic-card label="This Month's Bookings" icon="event_note" tone="info" [value]="monthBookings()" [loading]="bookingsLoading()" />
          <app-statistic-card label="Today's Inbound" icon="call_received" tone="info" [value]="s().todaysInbound" [loading]="loading()" />
          <app-statistic-card label="Pending In Scan" icon="pending_actions" tone="warning" [value]="s().pendingInScan" [loading]="loading()" />
          <app-statistic-card label="Shipments At Hub" icon="inventory_2" tone="brand" [value]="s().shipmentsAtHub" [loading]="loading()" />
          <app-statistic-card label="Pending Sorting" icon="sort" tone="warning" [value]="s().pendingSorting" [loading]="loading()" />
          <app-statistic-card label="Ready For Dispatch" icon="local_shipping" tone="success" [value]="s().readyForDispatch" [loading]="loading()" />
          <app-statistic-card label="Dispatched Today" icon="send" tone="success" [value]="s().dispatchedToday" [loading]="loading()" />
          <app-statistic-card label="Pending Exceptions" icon="report_problem" tone="danger" [value]="s().pendingExceptions" [loading]="loading()" />
          <app-statistic-card label="Today's Manifest Creations" icon="qr_code_scanner" tone="info" [value]="s().todaysLoadSheets" [loading]="loading()" />
        </div>

        <div class="two">
          <app-card [title]="'Incoming to your hub (' + incomingTotal() + ')'" subtitle="Dispatched and on the way — receive them at In Scan.">
            @if (!incoming().length) { <p class="empty">Nothing is on its way to this hub.</p> } @else {
              <div class="tbl__wrap"><table class="tbl">
                <thead><tr><th>Shipment No.</th><th>From</th><th>Route</th><th class="r">Weight</th></tr></thead>
                <tbody>
                  @for (x of incoming(); track x.id) {
                    <tr><td class="b">{{ x.shipmentNumber }}</td><td>{{ name(x.bookingBranchId) }}</td>
                      <td>{{ x.fromCity || '—' }} → {{ x.toCity || '—' }}</td><td class="r">{{ x.chargeableWeight }} kg</td></tr>
                  }
                </tbody></table></div>
              <div class="more"><app-button variant="stroked" (pressed)="go('/hub-operations/in-scan')">Go to In Scan</app-button></div>
            }
          </app-card>

          <app-card [title]="'At your hub — awaiting action (' + atHubTotal() + ')'" subtitle="Received and not yet on a Manifest Creation or DRS.">
            @if (!atHub().length) { <p class="empty">No shipment is waiting at this hub.</p> } @else {
              <div class="tbl__wrap"><table class="tbl">
                <thead><tr><th>Shipment No.</th><th>From</th><th>To</th><th class="r">Weight</th></tr></thead>
                <tbody>
                  @for (x of atHub(); track x.id) {
                    <tr><td class="b">{{ x.shipmentNumber }}</td><td>{{ name(x.bookingBranchId) }}</td>
                      <td>{{ x.toCity || '—' }}</td><td class="r">{{ x.chargeableWeight }} kg</td></tr>
                  }
                </tbody></table></div>
              <div class="more">
                <app-button icon="add_box" (pressed)="go('/hub-operations/load-sheet')">Create Manifest Creation</app-button>
                <app-button variant="stroked" icon="directions_run" (pressed)="goDrs()">Generate DRS</app-button>
              </div>
            }
          </app-card>
        </div>

        <app-card [title]="'Manifest Creations from your hub — ready to out-scan / dispatch (' + openSheets().length + ')'">
          @if (!openSheets().length) { <p class="empty">No open Manifest Creation from this hub.</p> } @else {
            <div class="tbl__wrap"><table class="tbl">
              <thead><tr><th>Manifest Creation</th><th>To</th><th class="r">Parcels</th><th class="r">Weight</th></tr></thead>
              <tbody>
                @for (m of openSheets(); track m.id) {
                  <tr><td class="b">{{ m.manifestNumber }}</td><td>{{ name(m.deliveryBranchId) }}</td>
                    <td class="r">{{ m.shipmentCount }}</td><td class="r">{{ m.totalWeight }} kg</td></tr>
                }
              </tbody></table></div>
            <div class="more">
              <app-button variant="stroked" icon="outbox" (pressed)="go('/hub-operations/out-scan')">Out Scan</app-button>
              <app-button variant="stroked" icon="outbound" (pressed)="go('/hub-operations/dispatch')">Dispatch</app-button>
            </div>
          }
        </app-card>

        <app-card title="Quick Actions">
          <div class="qa">
            <app-button icon="move_to_inbox" (pressed)="go('/hub-operations/in-scan')">In Scan</app-button>
            <app-button icon="sort" (pressed)="go('/hub-operations/sorting')">Sort Shipments</app-button>
            <app-button icon="qr_code_scanner" (pressed)="go('/hub-operations/load-sheet')">Create Manifest Creation</app-button>
            <app-button icon="outbox" (pressed)="go('/hub-operations/out-scan')">Out Scan</app-button>
            <app-button icon="outbound" (pressed)="go('/hub-operations/dispatch')">Dispatch</app-button>
            <app-button icon="report_problem" (pressed)="go('/hub-operations/exceptions')">Exceptions</app-button>
          </div>
        </app-card>
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; gap:12px; flex-wrap:wrap; }
    .head-actions { display:flex; align-items:flex-end; gap:8px; flex-wrap:wrap; }
    .grid { display:grid; grid-template-columns:repeat(auto-fill, minmax(200px, 1fr)); gap:16px; }
    .two { display:grid; grid-template-columns:repeat(auto-fit, minmax(min(420px, 100%), 1fr)); gap:16px; }
    .tbl__wrap { overflow-x:auto; }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; font:500 14px var(--font-sans); color:var(--content-muted); text-transform:uppercase; letter-spacing:.04em; padding:0 10px 8px; }
    .tbl td { padding:8px 10px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tbl .b { font-weight:600; }
    .tbl .r { text-align:right; }
    .more { display:flex; gap:10px; margin-top:12px; flex-wrap:wrap; }
    .qa { display:flex; flex-wrap:wrap; gap:10px; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
  `]
})
export class HubDashboard implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  protected readonly acting = inject(ActingBranchService);
  private readonly router = inject(Router);
  private readonly service = inject(HubOperationsService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly manifestService = inject(ManifestService);
  private readonly masterData = inject(MasterDataService);

  /** The user's own branch, or the one a user without a branch picked to act as. */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  private loads = new Subscription();
  readonly loading = signal(true);
  readonly s = signal<HubDashboardStats>({
    todaysInbound: 0, pendingInScan: 0, shipmentsAtHub: 0, pendingSorting: 0,
    readyForDispatch: 0, dispatchedToday: 0, pendingExceptions: 0, todaysLoadSheets: 0
  });

  /** Shipments booked at this hub today and month to date (booking date, the user's local day). */
  readonly todayBookings = signal(0);
  readonly monthBookings = signal(0);
  readonly bookingsLoading = signal(true);

  readonly incoming = signal<Shipment[]>([]);
  readonly incomingTotal = signal(0);
  readonly atHub = signal<Shipment[]>([]);
  readonly atHubTotal = signal(0);
  readonly openSheets = signal<Manifest[]>([]);
  private readonly names = signal<Map<string, string>>(new Map());

  protected name(id?: string | null): string { return (id && this.names().get(id)) || '—'; }

  constructor() {
    effect(() => {
      this.acting.effectiveId();
      untracked(() => this.load());
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Dashboard' }]);
    this.masterData.branchDirectory().subscribe((list) =>
      this.names.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`]))));
  }

  load(): void {
    // Dropping the previous load keeps a slow reply for the old hub from replacing the new one's.
    this.loads.unsubscribe();
    this.loads = new Subscription();
    const hub = this.myBranchId;
    if (!hub) return;
    this.loading.set(true);
    this.loads.add(this.service.dashboard(hub).subscribe({
      next: (stats) => { this.s.set(stats); this.loading.set(false); },
      error: () => { this.loading.set(false); this.notify.error('Could not load the hub dashboard.'); }
    }));
    const now = new Date();
    const today = isoDate(now);
    const monthStart = isoDate(new Date(now.getFullYear(), now.getMonth(), 1));
    this.bookingsLoading.set(true);
    let pending = 2;
    const countBookings = (from: string, into: typeof this.todayBookings) =>
      this.shipmentService.list({ page: 0, size: 1, bookingBranchId: hub, bookingDateFrom: from, bookingDateTo: today }).subscribe({
        next: (p) => { into.set(p.totalElements); if (--pending === 0) this.bookingsLoading.set(false); },
        error: () => { into.set(0); if (--pending === 0) this.bookingsLoading.set(false); }
      });
    this.loads.add(countBookings(today, this.todayBookings));
    this.loads.add(countBookings(monthStart, this.monthBookings));
    this.loads.add(this.shipmentService.list({ page: 0, size: 8, nextLocationId: hub, status: 'DISPATCHED' }).subscribe({
      next: (p) => { this.incoming.set(p.content); this.incomingTotal.set(p.totalElements); },
      error: () => { this.incoming.set([]); this.incomingTotal.set(0); }
    }));
    this.loads.add(this.shipmentService.list({ page: 0, size: 8, currentLocationId: hub, status: 'READY_FOR_MANIFEST' }).subscribe({
      next: (p) => { this.atHub.set(p.content); this.atHubTotal.set(p.totalElements); },
      error: () => { this.atHub.set([]); this.atHubTotal.set(0); }
    }));
    this.loads.add(this.manifestService.list({ page: 0, size: ALL_ROWS, status: 'CREATED', sort: 'createdAt,desc', flowType: 'STANDARD' }).subscribe({
      next: (p) => this.openSheets.set(p.content.filter((m) => m.bookingBranchId === hub)),
      error: () => this.openSheets.set([])
    }));
  }

  protected goDrs(): void {
    this.router.navigate(['/movement/out-for-delivery']);
  }

  protected go(path: string): void {
    this.router.navigateByUrl(path);
  }
}
