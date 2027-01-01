import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { DatePipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { HttpErrorResponse } from '@angular/common/http';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { ShipmentStatusBadge } from '@features/shipment/components/shipment-status-badge';
import { Manifest, Shipment } from '@core/models/shipment.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { AuthService } from '@core/auth/auth.service';
import { AppRole } from '@core/models/role.model';

/**
 * One open manifest's own card: heading (manifest number, lane, total weight, total
 * parcels) and its LR table underneath. Adding a shipment to a manifest already is the
 * "manifest creation created" milestone (V20, on direct request — there is no separate scan
 * action any more; see ManifestService.create and ShipmentStatus's own class doc), so
 * this card stays a read-only worklist by default — the next action for any of these
 * shipments is a Manifest Finalization. `showDispatchAction` opts a card into
 * surfacing that action itself (THC's own worklist), instead of every consumer building
 * its own trigger.
 * `showInScanAction` does the same for In Scan's pending-manifest worklist — receives
 * every shipment on the manifest that isn't `IN_SCAN` yet. `showRemoveAction` (Loading
 * Sheet only — a manifest is always still CREATED there) adds a per-row remove button
 * that calls `ManifestService.removeShipment` directly and reverts the shipment to
 * BOOKED; the card owns this mutation itself rather than delegating to a parent output,
 * the same way it already owns fetching its own shipment list.
 * `showPrintAction` (Manifest Creation) adds a Print button that just emits `print` with the
 * manifest — the card has no opinion on layout, the parent renders the actual sheet (see
 * `LoadingSheet.printLoadingSheet`, the same branded-challan approach THC's own print uses).
 */
@Component({
  selector: 'app-manifest-card',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, DatePipe, MatIconModule, UiCard, UiLoader, UiButton, ShipmentStatusBadge],
  template: `
    <app-card>
      <header class="mc">
        <div class="mc__main">
          <div class="mc__title">
            <span class="mc__no">{{ manifest().manifestNumber }}</span>
            <span [class]="'chip chip--' + statusTone()">{{ statusLabel() }}</span>
            @if (waitingLong()) {
              <span class="chip chip--warning"><mat-icon>schedule</mat-icon>Waiting {{ ageText() }}</span>
            }
          </div>

          <div class="route">
            <span class="route__end">
              <span class="route__name">{{ fromParts().name }}</span>
              @if (fromParts().sub) { <span class="route__sub">{{ fromParts().sub }}</span> }
            </span>
            <span class="route__line" aria-hidden="true"><mat-icon>local_shipping</mat-icon></span>
            <mat-icon class="route__down" aria-hidden="true">south</mat-icon>
            <span class="route__end">
              <span class="route__name">{{ toParts().name }}</span>
              @if (toParts().sub) { <span class="route__sub">{{ toParts().sub }}</span> }
            </span>
          </div>

          <dl class="facts">
            @if (manifest().dispatchedAt) {
              <div class="fact fact--key">
                <dt><mat-icon>task_alt</mat-icon>Finalized</dt>
                <dd>{{ manifest().dispatchedAt | date: 'dd MMM yyyy, hh:mm a' }} <span class="fact__ago">· {{ ageText() }} ago</span></dd>
              </div>
            }
            @if (manifest().createdAt) {
              <div class="fact"><dt><mat-icon>edit_calendar</mat-icon>Created</dt><dd>{{ manifest().createdAt | date: 'dd MMM yyyy, hh:mm a' }}</dd></div>
            }
            @if (manifest().driverName) {
              <div class="fact"><dt><mat-icon>badge</mat-icon>Driver</dt>
                <dd>{{ manifest().driverName }}@if (manifest().driverMobile) { · <a class="link" [href]="'tel:' + manifest().driverMobile">{{ manifest().driverMobile }}</a> }</dd></div>
            }
            <div class="fact"><dt><mat-icon>inventory_2</mat-icon>Load</dt><dd>{{ totalParcels() }} shipment{{ totalParcels() === 1 ? '' : 's' }} · {{ totalPackages() }} pkg{{ totalPackages() === 1 ? '' : 's' }} · {{ totalWeight() }} kg</dd></div>
          </dl>
        </div>

        <div class="mc__side">
          @if (showInScanAction()) {
            <div class="prog" [attr.aria-label]="receivedCount() + ' of ' + totalParcels() + ' received'">
              <div class="prog__head"><span><b>{{ receivedCount() }}</b> of {{ totalParcels() }} received</span>
                @if (pendingCount()) { <span class="prog__left">{{ pendingCount() }} left</span> } @else { <span class="prog__done">All in</span> }</div>
              <div class="prog__bar"><span [style.width.%]="receivedPct()"></span></div>
            </div>
          }
          <div class="actions">
            @if (showDispatchAction()) {
              <app-button icon="outbound" (pressed)="dispatch.emit(manifest())">Manifest Finalization</app-button>
            }
            @if (showPrintAction()) {
              <app-button variant="stroked" icon="print" (pressed)="print.emit(manifest())">{{ printCount() ? 'Reprint (' + printCount() + ')' : 'Print' }}</app-button>
              @if (printCount()) {
                <app-button variant="stroked" icon="history" (pressed)="printHistory.emit(manifest())">Print History</app-button>
              }
            }
            @if (showInScanAction()) {
              <app-button class="actions__main" icon="qr_code_scanner" [loading]="inScanLoading()"
                [disabled]="!pendingCount()" (pressed)="inScan.emit(manifest())">
                {{ pendingCount() ? 'Receive ' + pendingCount() + ' parcel' + (pendingCount() === 1 ? '' : 's') : 'All received' }}
              </app-button>
            }
          </div>
          <div class="side__links">
            @if (shipments().length) {
              <button type="button" class="link" (click)="expanded.set(!expanded())">
                <mat-icon>{{ expanded() ? 'expand_less' : 'expand_more' }}</mat-icon>{{ expanded() ? 'Hide' : 'Show' }} shipments
              </button>
            }
            @if (isAdmin) {
              <a class="link" [routerLink]="['/activity', 'Manifest', manifest().id]" [queryParams]="{ label: manifest().manifestNumber }"><mat-icon>history</mat-icon>Activity</a>
            }
          </div>
        </div>
      </header>

      @if (loading()) {
        <app-loader [minHeight]="100" caption="Loading…" />
      } @else if (!shipments().length) {
        <p class="empty">No shipments on this manifest.</p>
      } @else if (expanded()) {
        <div class="tbl__wrap">
          <table class="tbl">
            <thead>
              <tr>
                <th class="tbl--num">#</th><th>Shipment No.</th><th>Sender / Receiver</th><th>Route</th><th class="tbl--right">Qty</th><th class="tbl--right">Weight</th><th>Status</th>
                @if (showRemoveAction()) { <th></th> }
              </tr>
            </thead>
            <tbody>
              @for (s of shipments(); track s.id; let i = $index) {
                <tr>
                  <td class="tbl--num">{{ i + 1 }}</td>
                  <td><a class="lr" [routerLink]="['/shipments', s.id]">{{ s.shipmentNumber }}</a></td>
                  <td class="two">
                    <span class="two__a">{{ s.senderName }}</span>
                    <span class="two__b">to {{ s.receiverName }}</span>
                  </td>
                  <td class="two">
                    <span class="two__a">{{ s.toCity || '—' }}</span>
                    <span class="two__b">from {{ s.fromCity || '—' }}</span>
                  </td>
                  <td class="tbl--right tbl--w tbl--qty">{{ s.numberOfPackages ?? 0 }}</td>
                  <td class="tbl--right tbl--w">{{ s.chargeableWeight }} kg</td>
                  <td><app-shipment-status-badge [status]="s.status" /></td>
                  @if (showRemoveAction()) {
                    <td class="tbl--right">
                      <app-button variant="text" icon="remove_circle" [loading]="removingId() === s.id"
                        (pressed)="removeShipment(s)">Remove</app-button>
                    </td>
                  }
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </app-card>
  `,
  styles: [`
    :host { display:block; margin-bottom:var(--sp-5, 20px); }
    .mc { display:flex; justify-content:space-between; gap:24px; flex-wrap:wrap; padding-bottom:16px; margin-bottom:16px; border-bottom:1px solid var(--surface-border); }
    .mc__main { display:flex; flex-direction:column; gap:14px; min-width:0; flex:1 1 460px; }
    .mc__title { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
    .mc__no { font:700 19px var(--font-sans); color:var(--content-fg); letter-spacing:.01em; margin-right:4px; }
    .chip { display:inline-flex; align-items:center; gap:4px; padding:3px 10px; border-radius:var(--r-pill); font:600 12px var(--font-sans); }
    .chip mat-icon { font-size:15px; width:15px; height:15px; }
    .chip--info { background:var(--info-bg); color:var(--info); }
    .chip--success { background:var(--success-bg); color:var(--success); }
    .chip--warning { background:var(--warning-bg); color:var(--warning); }
    .chip--danger { background:var(--danger-bg); color:var(--danger); }
    .chip--neutral { background:var(--neutral-bg); color:var(--neutral); }

    .route { display:flex; align-items:center; gap:14px; flex-wrap:wrap; }
    .route__end { display:flex; flex-direction:column; min-width:0; }
    .route__name { font:600 17px var(--font-sans); color:var(--content-fg); }
    .route__sub { font:400 13px var(--font-sans); color:var(--content-muted); }
    .route__line { position:relative; flex:0 1 120px; min-width:60px; height:2px; background:repeating-linear-gradient(90deg, var(--surface-border) 0 6px, transparent 6px 10px); display:flex; justify-content:center; align-items:center; }
    .route__line mat-icon { background:var(--surface); color:var(--brand-500, var(--accent)); padding:0 6px; font-size:22px; width:34px; height:22px; }

    .facts { display:grid; grid-template-columns:repeat(auto-fit, minmax(220px, 1fr)); gap:8px 20px; margin:0; }
    .fact { display:flex; flex-direction:column; gap:1px; min-width:0; }
    .fact dt { display:inline-flex; align-items:center; gap:5px; font:600 11px var(--font-sans); color:var(--content-muted); text-transform:uppercase; letter-spacing:.06em; }
    .fact dt mat-icon { font-size:15px; width:15px; height:15px; }
    .fact dd { margin:0; font:500 14px var(--font-sans); color:var(--content-fg); }
    .fact--key dt, .fact--key dd { color:var(--success); }
    .fact--key dd { font-weight:600; }
    .fact__ago { font-weight:400; color:var(--content-muted); }

    .mc__side { display:flex; flex-direction:column; align-items:stretch; gap:12px; width:280px; max-width:100%; }
    .prog { display:flex; flex-direction:column; gap:6px; }
    .prog__head { display:flex; justify-content:space-between; align-items:baseline; font:400 14px var(--font-sans); color:var(--content-muted); }
    .prog__head b { font:700 18px var(--font-sans); color:var(--content-fg); }
    .prog__left { font:600 13px var(--font-sans); color:var(--warning); }
    .prog__done { font:600 13px var(--font-sans); color:var(--success); }
    .prog__bar { height:8px; border-radius:var(--r-pill); background:var(--surface-muted); overflow:hidden; }
    .prog__bar span { display:block; height:100%; background:var(--success); border-radius:inherit; transition:width .3s ease; }
    .actions { display:flex; gap:8px; flex-wrap:wrap; justify-content:flex-end; }
    .actions__main { flex:1; }
    .actions__main ::ng-deep button { width:100%; }
    .side__links { display:flex; justify-content:space-between; gap:12px; }
    .link { display:inline-flex; align-items:center; gap:4px; background:none; border:0; padding:0; cursor:pointer; color:var(--link); font:500 14px var(--font-sans); text-decoration:none; }
    .link:hover { text-decoration:underline; }
    .link mat-icon { font-size:18px; width:18px; height:18px; }

    .tbl__wrap { overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .tbl { width:100%; border-collapse:collapse; font:400 15px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 12px var(--font-sans); text-transform:uppercase; letter-spacing:.05em; white-space:nowrap; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; vertical-align:middle; }
    .tbl tbody tr:hover td { background:var(--surface-muted); }
    .tbl--right { text-align:right; }
    .tbl--num { width:44px; color:var(--content-muted); }
    .tbl--w { font-variant-numeric:tabular-nums; font-weight:600; }
    .lr { color:var(--link); font-weight:600; text-decoration:none; font-variant-numeric:tabular-nums; }
    .lr:hover { text-decoration:underline; }
    .two { white-space:normal; }
    .two__a { display:block; color:var(--content-fg); font-weight:500; }
    .two__b { display:block; font-size:13px; color:var(--content-muted); }
    .empty { font:400 16px var(--font-sans); color:var(--content-muted); text-align:center; padding:16px; }
    .route__down { display:none; color:var(--content-muted); }
    @media (max-width:760px){
      .mc__side { width:100%; }
      .route { flex-direction:column; align-items:flex-start; gap:2px; }
      .route__line { display:none; }
      .route__down { display:block; font-size:20px; width:20px; height:20px; margin:2px 0; }
      .facts { grid-template-columns:repeat(2, minmax(0, 1fr)); }
    }
  `]
})
export class ManifestCard implements OnInit {
  protected readonly isAdmin = inject(AuthService).hasAnyRole([AppRole.COMPANY_ADMIN, AppRole.SUPER_ADMIN]);
  private readonly manifestService = inject(ManifestService);
  private readonly notify = inject(NotificationService);
  private readonly confirm = inject(DialogService);

  readonly manifest = input.required<Manifest>();
  readonly branchNames = input<Map<string, string>>(new Map());
  readonly showDispatchAction = input(false);
  readonly showInScanAction = input(false);
  readonly showRemoveAction = input(false);
  readonly showPrintAction = input(false);
  /** How many times this manifest's Manifest Creation has been printed (0 = never). */
  readonly printCount = input(0);
  readonly inScanLoading = input(false);
  readonly dispatch = output<Manifest>();
  readonly inScan = output<Manifest>();
  readonly removed = output<Manifest>();
  readonly print = output<Manifest>();
  readonly printHistory = output<Manifest>();
  /** Once the shipments are loaded: how many still await receipt (In Scan hides cards at 0), and
   *  every shipment and AWB number on the manifest (In Scan's worklist search matches them). */
  readonly pendingLoaded = output<{ manifestId: string; pending: number; numbers: string[] }>();

  readonly shipments = signal<Shipment[]>([]);
  readonly loading = signal(true);
  readonly removingId = signal<string | null>(null);

  protected readonly fromLabel = computed(() =>
    this.manifest().pickupFromName || (this.branchNames().get(this.manifest().bookingBranchId) ?? 'Booking branch'));
  protected readonly toLabel = computed(() =>
    this.manifest().deliveryMode === 'DIRECT_COMPANY_DELIVERY'
      ? 'Direct Company Delivery'
      : (this.manifest().deliveryBranchId ? this.branchNames().get(this.manifest().deliveryBranchId!) : null)
        ?? 'Delivery branch');
  /** Branch labels read "NAME (CODE) · Manager"; the route shows the branch and the rest under it. */
  protected readonly fromParts = computed(() => splitLabel(this.fromLabel()));
  protected readonly toParts = computed(() => splitLabel(this.toLabel()));
  protected readonly statusLabel = computed(() => ({
    CREATED: 'Created', DISPATCHED: 'Finalized · In transit', COMPLETED: 'Received', CANCELLED: 'Cancelled'
  } as Record<string, string>)[this.manifest().status] ?? this.manifest().status);
  protected readonly statusTone = computed(() => ({
    CREATED: 'neutral', DISPATCHED: 'info', COMPLETED: 'success', CANCELLED: 'danger'
  } as Record<string, string>)[this.manifest().status] ?? 'neutral');
  /** Shipment table open by default; the operator can fold it to scan the list faster. */
  readonly expanded = signal(true);
  protected readonly receivedCount = computed(() => this.totalParcels() - this.pendingCount());
  protected readonly receivedPct = computed(() =>
    this.totalParcels() ? Math.round(this.receivedCount() / this.totalParcels() * 100) : 0);
  /** Time since Manifest Finalization, e.g. "3 h" or "2 days". */
  protected readonly ageText = computed(() => {
    const at = this.manifest().dispatchedAt;
    if (!at) return '';
    const mins = Math.max(0, Math.round((Date.now() - new Date(at).getTime()) / 60000));
    if (mins < 60) return `${mins} min`;
    const hours = Math.round(mins / 60);
    if (hours < 24) return `${hours} h`;
    const days = Math.round(hours / 24);
    return `${days} day${days === 1 ? '' : 's'}`;
  });
  /** In transit more than a day and not fully received yet — worth flagging on the worklist. */
  protected readonly waitingLong = computed(() => {
    const at = this.manifest().dispatchedAt;
    return this.showInScanAction() && !!at && this.pendingCount() > 0
      && Date.now() - new Date(at).getTime() > 24 * 3600 * 1000;
  });
  protected readonly totalWeight = computed(() =>
    this.shipments().reduce((sum, s) => sum + (s.chargeableWeight ?? 0), 0));
  protected readonly totalParcels = computed(() => this.shipments().length);
  /** Packages (QTY) across the manifest's shipments. */
  protected readonly totalPackages = computed(() =>
    this.shipments().reduce((sum, s) => sum + (s.numberOfPackages ?? 0), 0));
  /** Shipments still awaiting receipt. Only DISPATCHED can be in-scanned (DISPATCHED -> IN_SCAN);
   *  one already received and since moved on (DRS, DELIVERED…) is not pending again. */
  protected readonly pendingCount = computed(() =>
    this.shipments().filter((s) => s.status === 'DISPATCHED').length);

  ngOnInit(): void {
    this.manifestService.shipments(this.manifest().id).subscribe({
      next: (s) => {
        this.shipments.set(s); this.loading.set(false);
        this.pendingLoaded.emit({
          manifestId: this.manifest().id, pending: this.pendingCount(),
          numbers: s.flatMap((x) => [x.shipmentNumber, x.trackingNumber].filter((n): n is string => !!n))
        });
      },
      error: () => { this.shipments.set([]); this.loading.set(false); }
    });
  }

  protected removeShipment(shipment: Shipment): void {
    this.confirm.confirm({
      title: 'Remove shipment',
      message: `${shipment.shipmentNumber} will come off this manifest and go back to BOOKED.`,
      confirmLabel: 'Remove', danger: true
    }).subscribe((ok) => { if (ok) this.doRemove(shipment.id); });
  }

  private doRemove(shipmentId: string): void {
    this.removingId.set(shipmentId);
    this.manifestService.removeShipment(this.manifest().id, shipmentId).subscribe({
      next: () => {
        this.shipments.update((list) => list.filter((s) => s.id !== shipmentId));
        this.removingId.set(null);
        this.notify.success('Shipment removed — back to BOOKED.');
        this.removed.emit(this.manifest());
      },
      error: (e: HttpErrorResponse) => {
        this.removingId.set(null);
        this.notify.error(e.error?.message ?? 'Could not remove the shipment.');
      }
    });
  }
}

function splitLabel(label: string): { name: string; sub: string } {
  const [name, ...rest] = label.split(' · ');
  return { name, sub: rest.join(' · ') };
}
