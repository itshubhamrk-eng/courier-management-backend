import { ChangeDetectionStrategy, Component, OnInit, effect, inject, signal, untracked } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Subscription, merge } from 'rxjs';
import { debounceTime } from 'rxjs/operators';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AuthService } from '@core/auth/auth.service';
import { AppRole } from '@core/models/role.model';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { ShipmentStatusBadge } from '@features/shipment/components/shipment-status-badge';
import { Shipment, ShipmentStatus } from '@core/models/shipment.model';
import { ShipmentService } from '@features/shipment/shipment.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentMovementService } from './shipment-movement.service';
import { branchLabel } from '@shared/utils/branch-label.util';
import { Page, PageQuery, emptyPage } from '@core/models/page.model';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiPagination } from '@shared/components/ui-pagination/ui-pagination';
import { withReason } from '@shared/utils/error-reason.util';

const PENDING_STATUSES: ShipmentStatus[] = ['IN_SCAN', 'OUT_FOR_DELIVERY'];
/** Needs a DRS. At a hub a received parcel waits as READY_FOR_MANIFEST, the same ones Generate DRS lists. */
const needsDrs = (s: ShipmentStatus): boolean => s === 'IN_SCAN' || s === 'READY_FOR_MANIFEST';

/** Pending Delivery — this branch's own IN_SCAN / OUT_FOR_DELIVERY shipments, one row per
 *  order; a company admin who has not picked a branch sees every branch's. Out For Delivery assigns in place (one click, needs the delivery-user picker
 *  above); Deliver navigates to the Delivery page instead of submitting inline — closing
 *  a delivery wants POD (signature/photo), OTP and remarks, not a bare API call. */
@Component({
  selector: 'app-pending-delivery',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiCard, UiLoader, UiButton, UiInput, UiSelect, UiPagination, ShipmentStatusBadge],
  template: `
    <div class="page">
      <header class="page__head" data-tour="pending-delivery-head">
        <div><h1 class="text-h1">Pending Delivery</h1>
          <p class="text-caption">{{ page().totalElements }} shipment(s) at {{ myBranchId ? (acting.canAct() ? 'this branch' : 'your branch') : 'all branches' }}, waiting to go out or be delivered.</p></div>
        <div class="head-actions">
          <app-act-as-branch />
          @if (myBranchId || seesAll) {
            <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
          }
        </div>
      </header>

      @if (!myBranchId && !seesAll) {
        <app-card><p class="empty">{{ acting.canAct() ? 'Pick a branch or hub above.' : 'No branch assigned — ask an admin.' }}</p></app-card>
      } @else {
        <app-card>
          <div class="filters">
            <app-input [control]="searchControl" label="Search" placeholder="Shipment No." />
            <app-select [control]="statusControl" label="Status" [options]="statusOptions" />
            <app-select [control]="deliveryUserControl" label="Delivery User (for DRS)" [options]="userOptions()" placeholder="Select delivery user" />
          </div>
        </app-card>

        @if (loading()) {
          <app-loader [minHeight]="120" caption="Loading…" />
        } @else if (!page().content.length) {
          <app-card><p class="empty">Nothing pending delivery matches.</p></app-card>
        } @else {
          <app-card>
            <div class="tbl__wrap">
              <table class="tbl">
                <thead>
                  <tr><th>#</th><th>Shipment No.</th><th>Receiver</th><th>From</th><th>To</th><th>Status</th><th class="tbl--right">Actions</th></tr>
                </thead>
                <tbody>
                  @for (s of page().content; track s.id; let i = $index) {
                    <tr class="tbl__row">
                      <td>{{ page().page * page().size + i + 1 }}</td>
                      <td><a class="link" href="" (click)="$event.preventDefault(); goToDeliver(s)">{{ s.shipmentNumber }}</a></td>
                      <td class="wrap">{{ s.receiverName }}</td>
                      <td class="wrap">{{ branchNames().get(s.bookingBranchId) || '—' }}<span class="sub">{{ s.fromCity || '—' }}</span></td>
                      <td class="wrap">{{ s.deliveryBranchId ? (branchNames().get(s.deliveryBranchId) || '—') : 'Direct Company Delivery' }}<span class="sub">{{ s.toCity || '—' }}</span></td>
                      <td><app-shipment-status-badge [status]="s.status" /></td>
                      <td class="tbl--right" (click)="$event.stopPropagation()">
                        <div class="rowbtns">
                          @if (needsDrs(s.status)) {
                            <app-button variant="stroked" icon="directions_run" [disabled]="!deliveryUserControl.value"
                              [loading]="assigningId() === s.id" (pressed)="outForDeliveryOne(s)">DRS</app-button>
                          } @else {
                            <app-button icon="task_alt" (pressed)="goToDeliver(s)">Upload POD / Deliver</app-button>
                          }
                        </div>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          </app-card>
          <app-pagination [page]="page()" (pageChange)="load($event)" />
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; gap:12px; flex-wrap:wrap; }
    .head-actions { display:flex; align-items:flex-end; gap:8px; flex-wrap:wrap; }
    .filters { display:flex; gap:16px; flex-wrap:wrap; }
    .filters > * { flex:1 1 200px; min-width:0; }
    .link { color:var(--brand-600); text-decoration:none; cursor:pointer; } .link:hover, .link:focus-visible { text-decoration:underline; color:var(--brand-700); }
    .tbl__row:hover { background:var(--surface-muted); }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .tbl__wrap { overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tbl td.wrap { white-space:normal; min-width:110px; }
    .sub { display:block; font-size:15px; color:var(--content-muted); }
    .tbl--right { text-align:right; }
    .rowbtns { display:flex; justify-content:flex-end; gap:8px; }
  `]
})
export class PendingDelivery implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  protected readonly acting = inject(ActingBranchService);
  private readonly router = inject(Router);
  private readonly shipmentService = inject(ShipmentService);
  private readonly masterData = inject(MasterDataService);
  private readonly movementService = inject(ShipmentMovementService);

  /** The user's own branch, or the one a user without a branch picked to act as. */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  /** A company admin with no branch picked works every branch's list. */
  protected readonly seesAll = this.acting.canAct() && inject(AuthService).hasAnyRole([AppRole.COMPANY_ADMIN]);
  private loadSub?: Subscription;
  protected readonly needsDrs = needsDrs;
  private readonly hubIds = signal<Set<string>>(new Set());

  readonly loading = signal(true);
  readonly page = signal<Page<Shipment>>(emptyPage());
  readonly searchControl = new FormControl('');
  readonly statusControl = new FormControl<'ALL' | ShipmentStatus>('ALL');
  readonly statusOptions: SelectOption[] = [
    { value: 'ALL', label: 'In Scan + DRS' },
    { value: 'OUT_FOR_DELIVERY', label: 'DRS (ready to deliver)' },
    { value: 'IN_SCAN', label: 'In Scan (needs DRS)' }
  ];
  readonly userOptions = signal<SelectOption[]>([]);
  readonly assigningId = signal<string | null>(null);
  readonly deliveryUserControl = new FormControl<string | null>(null);
  /** Branch id -> "Name (CODE)" for the worklist's From Branch / To Branch column — same
   *  `branchDirectory()` lookup Manifest Creation/Manifest Finalization already use for the same reason. */
  readonly branchNames = signal<Map<string, string>>(new Map());

  constructor() {
    effect(() => {
      this.acting.effectiveId();
      untracked(() => this.load(0));
    });
    merge(this.searchControl.valueChanges.pipe(debounceTime(300)), this.statusControl.valueChanges)
      .pipe(takeUntilDestroyed()).subscribe(() => this.load(0));
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Operations' }, { label: 'Pending Delivery' }]);
    this.movementService.userOptions().subscribe((u) =>
      this.userOptions.set(u.map((x) => ({ value: x.id, label: x.label }))));
    this.masterData.branchDirectory().subscribe((list) => {
      this.branchNames.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`])));
      this.hubIds.set(new Set(list.filter((b) => b.branchType === 'HUB').map((b) => b.id)));
      if (this.isHub()) this.load(0);
    });
  }

  private isHub(): boolean { const id = this.myBranchId; return !!id && this.hubIds().has(id); }

  private statuses(): ShipmentStatus[] {
    const picked = this.statusControl.value;
    const base = picked && picked !== 'ALL' ? [picked] : PENDING_STATUSES;
    return this.isHub() && base.includes('IN_SCAN') ? [...base, 'READY_FOR_MANIFEST'] : base;
  }

  load(index = this.page().page): void {
    this.loadSub?.unsubscribe();
    if (!this.myBranchId && !this.seesAll) { this.page.set(emptyPage()); this.loading.set(false); return; }
    this.loading.set(true);
    this.loadSub = this.shipmentService.list({
      page: index, size: 50, sort: 'bookingDate,asc',
      status: this.statuses(),
      pendingDeliveryAt: this.myBranchId ?? undefined,
      search: this.searchControl.value?.trim() || undefined
    } as unknown as PageQuery).subscribe({
      next: (p) => {
        // The last row of the last page was just delivered: step back instead of showing nothing.
        if (!p.content.length && index > 0) { this.load(Math.max(0, p.totalPages - 1)); return; }
        this.page.set(p);
        this.loading.set(false);
      },
      error: (err: unknown) => { this.page.set(emptyPage()); this.loading.set(false); this.notify.error(withReason('Could not load shipments.', err)); }
    });
  }

  outForDeliveryOne(s: Shipment): void {
    const deliveryUserId = this.deliveryUserControl.value;
    if (!deliveryUserId || this.assigningId()) return;
    this.assigningId.set(s.id);
    this.movementService.outForDelivery({ shipmentIds: [s.id], deliveryUserId }).subscribe({
      next: (r) => {
        this.assigningId.set(null);
        const failed = r.results.find((o) => !o.success);
        if (failed) this.notify.error(failed.message ?? 'Could not assign.');
        else this.notify.success(`${s.shipmentNumber} DRS.`);
        this.load();
      },
      error: (e: HttpErrorResponse) => { this.assigningId.set(null); this.notify.error(e.error?.message ?? 'Could not assign.'); }
    });
  }

  goToDeliver(s: Shipment): void {
    if (s.status !== 'OUT_FOR_DELIVERY') {
      this.notify.error(`${s.shipmentNumber} is not on a DRS yet. Choose a delivery user and press DRS first.`);
      return;
    }
    this.router.navigate(['/movement/delivery'], { queryParams: { trackingNumber: s.trackingNumber, from: 'pending' } });
  }
}
