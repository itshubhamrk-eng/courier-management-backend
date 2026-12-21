import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { Observable, Subscription, of } from 'rxjs';
import { filter, map, switchMap } from 'rxjs/operators';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { ALL_ROWS } from '@core/models/page.model';
import { Manifest, Shipment } from '@core/models/shipment.model';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { PrintLogService } from '@features/print-log/print-log.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { askAboutEwayBills } from '@shared/utils/eway-bill-warning.util';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { SelectOption, UiSelect } from '@shared/components/ui-select/ui-select';
import { branchLabel } from '@shared/utils/branch-label.util';
import { packageId } from '@features/shipment/shipment-label-print.util';
import { HubOperationsService } from './hub-operations.service';
import { renderHubManifestHtml } from './hub-manifest-print.util';

/** Send To tag shown after each destination's name. */
const DESTINATION_KIND: Record<string, string> = { HUB: 'Hub', CP: 'CP', BRANCH: 'Branch', PICKUP_DELIVERY_PARTNER: 'Vendor' };

export type Readiness = 'READY' | 'NEEDS_DETAILS' | 'EMPTY';
type Filter = 'ALL' | Readiness;

/** Hub Manifest Dispatch: one card per created manifest at this hub, each with its route,
 *  vehicle / driver, totals and the shipments on it, plus Edit, Dispatch, Print and Delete.
 *  **Dispatch** opens the driver / vehicle form inside the card; confirming saves a changed
 *  driver or vehicle first, out-scans every shipment (a hub's manifest may only leave once each
 *  is out-scanned), then dispatches. **Edit** changes shipments or destination on Manifest
 *  Creation (`?edit=<id>`), which comes back here (`?select=<id>`). **Delete** cancels a manifest
 *  still created and puts its shipments back in stock. */
@Component({
  selector: 'app-hub-manifest-dispatch',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, DatePipe, MatIconModule, ActAsBranch, UiButton, UiInput, UiLoader, UiSelect],
  template: `
    <div class="page">
      <header class="page__head">
        <div>
          <h1 class="text-h1">Manifest Dispatch</h1>
          <p class="text-caption">Manifests made at this hub, waiting to leave.</p>
        </div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="reload()">Refresh</app-button>
        </div>
      </header>

      @if (!isHub()) {
        @if (branchesLoaded()) { <p class="app-card empty">This page is for hubs. Choose a hub to continue.</p> }
        @else { <app-loader [minHeight]="160" caption="Loading…" /> }
      } @else {
        <div class="app-card bar">
          <input class="scan" type="text" aria-label="Search manifest or destination" placeholder="Search manifest no. or destination" autocomplete="off"
                 [formControl]="searchControl" (keydown.escape)="searchControl.reset('')" />
          <div class="chips" role="group" aria-label="Show">
            @for (f of filters; track f.value) {
              <button type="button" class="chip" [class.chip--on]="filterBy() === f.value" [attr.aria-pressed]="filterBy() === f.value"
                      (click)="filterBy.set(f.value)">{{ f.label }} <b>{{ count(f.value) }}</b></button>
            }
          </div>
        </div>

        @if (loading()) {
          <app-loader [minHeight]="160" caption="Loading…" />
        } @else {
          @if (loadFailed()) { <p class="app-card warn" role="alert">Manifests could not be loaded. Press Refresh to try again.</p> }
          @if (!manifests().length) {
            @if (!loadFailed()) { <p class="app-card empty">No manifest is waiting. A manifest made on Manifest Creation shows here.</p> }
          } @else if (!visible().length) {
            <p class="app-card empty">No manifest matches.</p>
          } @else {
            <div class="cards">
              @for (m of visible(); track m.id) {
                <article class="app-card mc" [id]="'mf-' + m.id" [class.mc--hl]="highlightId() === m.id" [attr.aria-label]="'Manifest ' + m.manifestNumber">
                  <header class="mc__head">
                    <div class="mc__title">
                      <span class="mc__no">{{ m.manifestNumber }}</span>
                      @switch (readiness(m)) {
                        @case ('READY') { <span class="tag tag--ok">Ready</span> }
                        @case ('EMPTY') { <span class="tag">Empty</span> }
                        @default { <span class="tag tag--warn">Created</span> }
                      }
                    </div>
                    <div class="mc__actions">
                      <app-button variant="stroked" icon="edit" [disabled]="busy()" (pressed)="editShipments(m)">Edit</app-button>
                      <app-button icon="local_shipping" [disabled]="!m.shipmentCount || busy()" (pressed)="openDispatch(m)">Dispatch</app-button>
                      <app-button variant="stroked" icon="print" [disabled]="rowsLoading(m.id)" (pressed)="print(m)">Print</app-button>
                      <button type="button" class="icon-btn" [attr.aria-label]="'Delete ' + m.manifestNumber" title="Delete manifest"
                              [disabled]="busy()" (click)="remove(m)"><mat-icon>delete</mat-icon></button>
                    </div>
                  </header>

                  <dl class="facts">
                    <div><dt>Created</dt><dd>{{ m.createdAt ? (m.createdAt | date: 'dd MMM yyyy, h:mm a') : '—' }}</dd></div>
                    <div class="facts__wide"><dt>From → To</dt><dd>{{ short(m.bookingBranchId) }} → {{ short(m.deliveryBranchId) }} <span class="muted">· {{ kind(m.deliveryBranchId) }}</span></dd></div>
                    <div><dt>Vehicle / driver</dt>
                      <dd>@if (m.vehicleId || m.driverName) { {{ m.vehicleId ? vehicleName(m.vehicleId) : '—' }} · {{ m.driverName || '—' }}@if (m.driverMobile) { <span class="muted"> · {{ m.driverMobile }}</span> } } @else { — }</dd></div>
                  </dl>

                  @if (openId() === m.id) {
                    <form class="df" [formGroup]="form" (ngSubmit)="dispatch()" aria-label="Dispatch details">
                      <div class="df__grid">
                        <app-input [control]="c('driverName')" label="Driver name" [required]="true" placeholder="Enter driver name" [maxLength]="120" />
                        <app-input [control]="c('driverMobile')" type="tel" [mobile]="true" label="Driver contact no." [required]="true" placeholder="e.g. 9876543210" />
                        <div>
                          <app-select [control]="c('vehicleId')" label="Vehicle *" [options]="vehicleOptions()" placeholder="Select vehicle" />
                          @if (needVehicle()) { <p class="text-caption bad" role="alert">Choose a vehicle.</p> }
                        </div>
                        <app-input [control]="c('bagCount')" type="number" [min]="0" label="Bags" placeholder="0" />
                        @if (hiredSelected() && !addingVehicle()) { <app-input [control]="c('hireCharge')" type="number" [min]="0" label="Vehicle charge (optional)" placeholder="0.00" /> }
                      </div>
                      @if (addingVehicle()) {
                        <div class="newveh" role="group" aria-label="Hired Vehicle" (keydown.enter)="$event.preventDefault(); saveNewVehicle()">
                          <app-input [control]="newVehicleNumber" label="Vehicle no." [required]="true" placeholder="e.g. MH12AB1234" [maxLength]="30" />
                          <app-input [control]="newVehicleCharge" type="number" [min]="0" label="Charge (optional)" placeholder="0.00" />
                          <app-input [control]="newVehicleNote" label="Description (optional)" placeholder="e.g. owner or vehicle type" [maxLength]="500" />
                          <div class="newveh__bar">
                            <app-button variant="stroked" (pressed)="cancelAddVehicle()">Cancel</app-button>
                            <app-button [loading]="savingVehicle()" (pressed)="saveNewVehicle()">Add Hired Vehicle</app-button>
                          </div>
                        </div>
                      } @else if (canAddVehicle) {
                        <button type="button" class="link" (click)="addingVehicle.set(true)">Hired Vehicle</button>
                      }
                      <div class="df__bar">
                        <app-button variant="stroked" [disabled]="dispatching() || saving()" (pressed)="closeDispatch()">Cancel</app-button>
                        @if (changed()) {
                          <app-button variant="stroked" [loading]="saving()" [disabled]="dispatching()" (pressed)="saveDetails()">Save details</app-button>
                        }
                        <app-button type="submit" icon="outbound" [loading]="dispatching()"
                                    [disabled]="rowsLoading(m.id) || addingVehicle() || saving()">Confirm dispatch</app-button>
                      </div>
                    </form>
                  }

                  <div class="sum">
                    <span><b>{{ m.shipmentCount }}</b> shipments</span>
                    <span><b>{{ m.totalPackages }}</b> pcs</span>
                    <span><b>{{ weight(m.totalWeight) }}</b></span>
                    <span><b>{{ m.bagCount ?? 0 }}</b> bags</span>
                  </div>

                  @if (rowsLoading(m.id)) {
                    <p class="muted pad">Loading shipments…</p>
                  } @else if (!(rowsById()[m.id] ?? []).length) {
                    <p class="muted pad">No shipments on this manifest. Add some with Edit.</p>
                  } @else {
                    <div class="tbl__wrap">
                      <table class="tbl">
                        <thead><tr><th>Shipment no</th><th>Receiver</th><th>Destination</th><th class="r">Qty</th><th class="r">Wt</th><th>Paymode</th></tr></thead>
                        <tbody>
                          @for (s of rowsById()[m.id]; track s.id) {
                            <tr>
                              <td class="no">{{ s.shipmentNumber }}</td>
                              <td>{{ s.receiverName }}</td>
                              <td>{{ destination(s) }}</td>
                              <td class="r">{{ s.numberOfPackages ?? '—' }}</td>
                              <td class="r">{{ s.chargeableWeight }}</td>
                              <td>{{ paymentMode(s) }}</td>
                            </tr>
                          }
                        </tbody>
                      </table>
                    </div>
                  }
                </article>
              }
            </div>
          }
        }
      }
    </div>
  `,
  styles: [`
    .head-actions { display:flex; flex-wrap:wrap; align-items:flex-end; gap:10px; }
    .bar { display:flex; flex-wrap:wrap; align-items:center; gap:12px; padding:14px 16px; margin-bottom:16px; }
    .scan { flex:1 1 280px; min-width:0; height:46px; box-sizing:border-box; padding:0 16px; border:1px solid var(--surface-border); border-radius:var(--r-field); background:var(--surface); font:500 16px var(--font-sans); color:var(--content-fg); }
    .scan::placeholder { color:var(--content-muted); }
    .scan:focus { outline:0; border-color:var(--brand-600); box-shadow:0 0 0 3px var(--brand-100); }
    .chips { display:flex; flex-wrap:wrap; gap:8px; }
    .chip { height:36px; padding:0 14px; border:1px solid var(--surface-border); border-radius:999px; background:var(--surface); color:var(--content-fg); font:500 15px var(--font-sans); cursor:pointer; }
    .chip b { margin-left:4px; font-weight:700; }
    .chip--on { background:var(--content-fg); border-color:var(--content-fg); color:var(--surface); }
    .warn { padding:12px 16px; background:var(--warning-bg); color:var(--content-fg); font:500 15px var(--font-sans); }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:32px 20px; margin:0; }
    .muted { color:var(--content-muted); }
    .pad { margin:0; padding:16px 20px; font:400 15px var(--font-sans); }
    .cards { display:flex; flex-direction:column; gap:20px; }
    .mc { padding:0; overflow:hidden; }
    .mc--hl { box-shadow:0 0 0 2px var(--brand-600); }
    .mc__head { display:flex; flex-wrap:wrap; justify-content:space-between; align-items:center; gap:12px; padding:18px 20px 8px; }
    .mc__title { display:flex; align-items:center; gap:12px; }
    .mc__no { font:700 22px var(--font-mono, ui-monospace, monospace); color:var(--brand-600); letter-spacing:.01em; }
    .mc__actions { display:flex; flex-wrap:wrap; align-items:center; gap:8px; }
    .icon-btn { display:inline-flex; align-items:center; justify-content:center; width:44px; height:44px; border:1px solid var(--surface-border); border-radius:999px; background:var(--surface); color:var(--danger); cursor:pointer; }
    .icon-btn:hover:not(:disabled) { background:var(--danger-bg, #fdecec); }
    .icon-btn:disabled { opacity:.5; cursor:default; }
    .tag { display:inline-block; white-space:nowrap; padding:3px 12px; border-radius:999px; background:var(--surface-muted); color:var(--content-fg); font:600 14px var(--font-sans); }
    .tag--ok { background:var(--success-bg, #e7f6ec); color:var(--success, #1e7a3a); }
    .tag--warn { background:var(--warning-bg); color:var(--warning-fg, #9a5b00); }
    .facts { display:grid; grid-template-columns:minmax(0,1fr) minmax(0,2fr) minmax(0,1.4fr); gap:12px 24px; margin:0; padding:8px 20px 16px; }
    .facts dt { font:600 13px var(--font-sans); text-transform:uppercase; letter-spacing:.04em; color:var(--content-muted); }
    .facts dd { margin:2px 0 0; font:400 16px var(--font-sans); color:var(--content-fg); }
    .df { display:flex; flex-direction:column; gap:12px; margin:0 20px 16px; padding:16px; border:1px solid var(--surface-border); border-radius:var(--r-field); background:var(--surface-muted); }
    .df__grid { display:grid; grid-template-columns:repeat(auto-fit, minmax(200px, 1fr)); gap:12px; align-items:start; }
    .df__bar { display:flex; flex-wrap:wrap; justify-content:flex-end; gap:8px; }
    .newveh { display:grid; grid-template-columns:repeat(auto-fit, minmax(200px, 1fr)); gap:12px; padding:14px; border:1px solid var(--surface-border); border-radius:var(--r-field); background:var(--surface); }
    .newveh__bar { grid-column:1 / -1; display:flex; flex-wrap:wrap; justify-content:flex-end; gap:8px; }
    .link { align-self:flex-start; padding:4px 0; border:0; background:none; color:var(--link); font:600 15px var(--font-sans); cursor:pointer; text-decoration:underline; }
    .bad { color:var(--danger); margin:4px 0 0; }
    .sum { display:flex; flex-wrap:wrap; gap:28px; padding:12px 20px; background:var(--surface-muted); border-top:1px solid var(--surface-border); border-bottom:1px solid var(--surface-border); font:400 16px var(--font-sans); color:var(--content-fg); }
    .sum b { font-weight:700; }
    .tbl__wrap { overflow:auto; max-height:420px; }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 20px; font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.04em; color:var(--content-muted); white-space:nowrap; position:sticky; top:0; background:var(--surface); }
    .tbl td { padding:10px 20px; border-top:1px solid var(--surface-border); }
    .tbl .r { text-align:right; font-variant-numeric:tabular-nums; }
    .tbl .no { font:600 16px var(--font-mono, ui-monospace, monospace); color:var(--brand-600); white-space:nowrap; }
    @media (max-width: 760px) { .facts { grid-template-columns:1fr; } }
  `]
})
export class HubManifestDispatch implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly auth = inject(AuthService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly confirm = inject(DialogService);
  private readonly permissions = inject(PermissionService);
  private readonly masterData = inject(MasterDataService);
  private readonly manifestService = inject(ManifestService);
  private readonly vehicleService = inject(VehicleService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly hubOperations = inject(HubOperationsService);
  private readonly printLog = inject(PrintLogService);
  private readonly acting = inject(ActingBranchService);

  private readonly branches = signal<{ id: string; type: string; label: string }[]>([]);
  readonly branchesLoaded = signal(false);
  private readonly hubId = computed(() => this.acting.effectiveId());
  readonly isHub = computed(() => this.branches().some((b) => b.id === this.hubId() && b.type === 'HUB'));
  private readonly paymentModes = signal<Map<string, string>>(new Map());

  readonly loading = signal(true);
  readonly loadFailed = signal(false);
  private loadSub: Subscription | null = null;
  private rowSubs: Subscription[] = [];
  readonly manifests = signal<Manifest[]>([]);
  /** Shipments on each manifest, by manifest id; a missing key is still loading. */
  readonly rowsById = signal<Record<string, Shipment[]>>({});

  readonly filters: { value: Filter; label: string }[] = [
    { value: 'ALL', label: 'All' }, { value: 'READY', label: 'Ready' },
    { value: 'NEEDS_DETAILS', label: 'Needs details' }, { value: 'EMPTY', label: 'Empty' }
  ];
  readonly filterBy = signal<Filter>('ALL');
  readonly searchControl = new FormControl('');
  readonly searchText = signal('');
  readonly visible = computed(() => {
    const q = this.searchText().trim().toLowerCase();
    const f = this.filterBy();
    return this.manifests().filter((m) => (f === 'ALL' || this.readiness(m) === f)
      && (!q || m.manifestNumber.toLowerCase().includes(q) || this.name(m.deliveryBranchId).toLowerCase().includes(q)));
  });

  /** The card whose dispatch form is open. */
  readonly openId = signal<string | null>(null);
  readonly open = computed(() => this.manifests().find((m) => m.id === this.openId()) ?? null);
  /** Card to outline after coming back from Manifest Creation (`?select=<id>`). */
  readonly highlightId = signal<string | null>(null);
  private pendingSelect: string | null = null;

  readonly dispatching = signal(false);
  readonly saving = signal(false);
  readonly deleting = signal(false);
  readonly busy = computed(() => this.dispatching() || this.saving() || this.deleting());
  private readonly submitTried = signal(false);

  readonly vehicleOptions = signal<SelectOption[]>([]);
  private readonly hiredVehicleIds = signal<Set<string>>(new Set());
  private readonly vehicleId = signal<string | null>(null);
  readonly needVehicle = computed(() => this.submitTried() && !this.vehicleId());
  readonly hiredSelected = computed(() => this.hiredVehicleIds().has(this.vehicleId() ?? ''));
  readonly addingVehicle = signal(false);
  readonly savingVehicle = signal(false);
  readonly newVehicleNumber = new FormControl('', [Validators.required, Validators.maxLength(30)]);
  readonly newVehicleCharge = new FormControl<number | null>(null, Validators.min(0));
  readonly newVehicleNote = new FormControl('', Validators.maxLength(500));
  /** Same rule the backend applies to adding a vehicle. */
  protected readonly canAddVehicle = this.permissions.hasAnyRole([AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER])
    || this.permissions.hasPermission('VEHICLE_CREATE');

  readonly form: FormGroup = this.fb.group({
    driverName: ['', [Validators.required, Validators.maxLength(120), Validators.pattern(/\S/)]],
    driverMobile: ['', [Validators.required, Validators.pattern(/^[0-9+\- ]{7,20}$/)]],
    vehicleId: [null as string | null, Validators.required],
    hireCharge: [null as number | null, Validators.min(0)],
    bagCount: [null as number | null, [Validators.min(0), Validators.max(9999), Validators.pattern(/^\d*$/)]]
  });
  private readonly formValue = signal(this.form.getRawValue());
  /** The driver or vehicle typed differs from what the manifest has saved. */
  readonly changed = computed(() => {
    const m = this.open();
    if (!m) return false;
    const v = this.formValue();
    return (v.driverName ?? '').trim() !== (m.driverName ?? '') || (v.driverMobile ?? '').trim() !== (m.driverMobile ?? '')
      || (v.vehicleId ?? null) !== (m.vehicleId ?? null) || this.hireCharge(v) !== (m.hireCharge ?? null)
      || this.bags(v) !== (m.bagCount ?? null);
  });

  constructor() {
    effect(() => {
      this.hubId();
      if (this.isHub()) untracked(() => this.reload());
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Manifest Dispatch' }]);
    this.pendingSelect = this.route.snapshot.queryParamMap.get('select');
    this.searchControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((v) => this.searchText.set(v ?? ''));
    this.form.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.formValue.set(this.form.getRawValue()));
    // A charge is agreed for one vehicle; it must not carry over to the next one picked.
    this.c('vehicleId').valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((v) => {
      if (v !== this.vehicleId()) this.c('hireCharge').reset(null);
      this.vehicleId.set(v);
    });
    this.masterData.branchDirectory().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (list) => {
        this.branches.set(list.map((b) => ({ id: b.id, type: b.branchType ?? '', label: `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}` })));
        this.branchesLoaded.set(true);
      },
      error: () => this.branchesLoaded.set(true)
    });
    this.masterData.options('payment-modes').pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (opts) => this.paymentModes.set(new Map(opts.map((o) => [String(o.value), o.label]))),
      error: () => undefined
    });
    this.vehicleService.list(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe((v) => {
      this.hiredVehicleIds.set(new Set(v.filter((x) => x.hired).map((x) => x.id)));
      this.vehicleOptions.set(v.map((x) => ({ value: x.id, label: x.hired ? `${x.vehicleNumber} — Hired` : x.vehicleNumber })));
    });
    this.destroyRef.onDestroy(() => { this.loadSub?.unsubscribe(); this.rowSubs.forEach((s) => s.unsubscribe()); });
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }
  protected name(id: string | null | undefined): string { return this.branches().find((b) => b.id === id)?.label ?? '—'; }
  /** "NAME (CODE)" without the manager / city tail. */
  protected short(id: string | null | undefined): string { return this.name(id).split(' · ')[0]; }
  protected kind(id: string | null | undefined): string {
    const type = this.branches().find((b) => b.id === id)?.type ?? '';
    return DESTINATION_KIND[type] ?? 'Branch';
  }
  protected vehicleName(id: string | null | undefined): string {
    if (!id) return 'Not added';
    return this.vehicleOptions().find((o) => o.value === id)?.label ?? 'Inactive vehicle';
  }
  protected weight(kg: number | null | undefined): string {
    return kg == null ? '—' : `${Number(kg).toLocaleString('en-IN', { maximumFractionDigits: 3 })} kg`;
  }
  protected destination(s: Shipment): string {
    return [...new Set([s.toCity, s.toDistrict].filter((x): x is string => !!x))].join(', ') || s.deliveryPincode || '—';
  }
  protected paymentMode(s: Shipment): string { return this.paymentModes().get(s.paymentModeId) ?? '—'; }
  protected rowsLoading(id: string): boolean { return !(id in this.rowsById()); }

  readiness(m: Manifest): Readiness {
    if (!m.shipmentCount) return 'EMPTY';
    return m.driverName && m.vehicleId && this.vehicleOptions().some((o) => o.value === m.vehicleId) ? 'READY' : 'NEEDS_DETAILS';
  }

  count(f: Filter): number {
    return f === 'ALL' ? this.manifests().length : this.manifests().filter((m) => this.readiness(m) === f).length;
  }

  reload(): void {
    if (!this.isHub()) return;
    this.loading.set(true);
    this.loadFailed.set(false);
    this.loadSub?.unsubscribe();
    this.loadSub = this.manifestService.list({
      page: 0, size: ALL_ROWS, status: 'CREATED', bookingBranchId: this.hubId() ?? undefined, sort: 'createdAt,desc', flowType: 'STANDARD'
    }).subscribe({
      next: (p) => {
        this.manifests.set(p.content.filter((m) => m.deliveryMode === 'BRANCH_DELIVERY'));
        this.loading.set(false);
        this.loadRows();
        const keepOpen = this.openId();
        if (keepOpen && !this.manifests().some((m) => m.id === keepOpen)) this.closeDispatch();
        const back = this.pendingSelect;
        this.pendingSelect = null;
        if (back && this.manifests().some((m) => m.id === back)) {
          this.highlightId.set(back);
          setTimeout(() => document.getElementById('mf-' + back)?.scrollIntoView({ block: 'start', behavior: 'smooth' }));
        }
      },
      error: () => { this.manifests.set([]); this.loadFailed.set(true); this.loading.set(false); this.closeDispatch(); }
    });
  }

  private loadRows(): void {
    this.rowSubs.forEach((s) => s.unsubscribe());
    this.rowsById.set({});
    this.rowSubs = this.manifests().map((m) => this.manifestService.shipments(m.id).subscribe({
      next: (rows) => this.rowsById.update((r) => ({ ...r, [m.id]: rows })),
      error: () => this.rowsById.update((r) => ({ ...r, [m.id]: [] }))
    }));
  }

  openDispatch(m: Manifest): void {
    this.openId.set(m.id);
    this.submitTried.set(false);
    this.cancelAddVehicle();
    // A vehicle made inactive since is not in the list, so it has to be chosen again.
    const vehicle = this.vehicleOptions().some((o) => o.value === m.vehicleId) ? m.vehicleId ?? null : null;
    this.vehicleId.set(vehicle);
    this.form.reset({ driverName: m.driverName ?? '', driverMobile: m.driverMobile ?? '', vehicleId: vehicle, hireCharge: vehicle ? m.hireCharge ?? null : null, bagCount: m.bagCount ?? null });
  }

  closeDispatch(): void {
    this.openId.set(null);
    this.form.reset();
    this.cancelAddVehicle();
  }

  editShipments(m: Manifest): void {
    this.router.navigate(['/hub-operations/load-sheet'], { queryParams: { edit: m.id } });
  }

  print(m: Manifest): void {
    const win = window.open('', '_blank');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the manifest.'); return; }
    const html = renderHubManifestHtml(m, this.rowsById()[m.id] ?? [], {
      companyName: this.auth.companyName() ?? 'Manifest',
      companyLogo: this.auth.companyLogo(),
      from: this.short(m.bookingBranchId),
      to: this.short(m.deliveryBranchId),
      vehicle: m.vehicleId ? this.vehicleName(m.vehicleId) : '—',
      paymentMode: (s) => this.paymentMode(s),
      destination: (s) => this.destination(s)
    });
    this.printLog.printWindow(win, html, 'LOADING_SHEET', m.id, m.manifestNumber);
  }

  remove(m: Manifest): void {
    if (this.busy()) return;
    this.confirm.confirm({
      title: `Delete ${m.manifestNumber}?`,
      message: `The manifest is cancelled and its ${m.shipmentCount} shipment(s) go back to stock at this hub, ready for another manifest.`,
      confirmLabel: 'Delete', danger: true
    }).pipe(
      filter(Boolean),
      switchMap(() => { this.deleting.set(true); return this.manifestService.delete(m.id); })
    ).subscribe({
      next: () => {
        this.deleting.set(false);
        if (this.openId() === m.id) this.closeDispatch();
        this.manifests.update((list) => list.filter((x) => x.id !== m.id));
        this.notify.success(`Manifest ${m.manifestNumber} deleted.`);
      },
      error: (e: HttpErrorResponse) => { this.deleting.set(false); this.notify.error(e.error?.message ?? 'Could not delete the manifest.'); }
    });
  }

  private hireCharge(v: { vehicleId?: string | null; hireCharge?: number | null }): number | null {
    return v.vehicleId && this.hiredVehicleIds().has(v.vehicleId) ? v.hireCharge ?? null : null;
  }

  private bags(v: { bagCount?: number | string | null }): number | null {
    return v.bagCount === null || v.bagCount === undefined || v.bagCount === '' ? null : Number(v.bagCount);
  }

  /** Saves the typed driver and vehicle onto the manifest (shipments and destination unchanged). */
  private persist(m: Manifest): Observable<Manifest> {
    const v = this.form.getRawValue();
    return this.manifestService.update(m.id, {
      deliveryBranchId: m.deliveryBranchId!,
      shipmentIds: (this.rowsById()[m.id] ?? []).map((s) => s.id),
      driverName: String(v.driverName).trim(),
      driverMobile: String(v.driverMobile).trim(),
      vehicleId: v.vehicleId as string,
      hireCharge: this.hireCharge(v),
      version: m.version,
      bagCount: this.bags(v)
    });
  }

  private valid(): boolean {
    this.submitTried.set(true);
    if (this.form.invalid) { this.form.markAllAsTouched(); return false; }
    return true;
  }

  saveDetails(): void {
    const m = this.open();
    if (!m || this.saving() || !this.valid()) return;
    this.saving.set(true);
    this.persist(m).subscribe({
      next: (saved) => {
        this.saving.set(false);
        this.manifests.update((list) => list.map((x) => x.id === saved.id ? { ...x, ...saved } : x));
        this.notify.success(`Manifest ${saved.manifestNumber} saved.`);
      },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the manifest.'); }
    });
  }

  dispatch(): void {
    const hub = this.hubId();
    const m = this.open();
    if (!hub || !m || this.dispatching() || !this.valid()) return;
    const v = this.form.getRawValue();
    const changed = this.changed();
    const rows = this.rowsById()[m.id] ?? [];
    this.confirm.confirm({
      title: `Dispatch ${m.manifestNumber}?`,
      message: `${m.shipmentCount} shipment(s) leave for ${this.name(m.deliveryBranchId)} with ${String(v.driverName).trim()}, ${this.vehicleName(v.vehicleId)}. All of them are marked out-scanned. It cannot be edited afterwards.`,
      confirmLabel: 'Dispatch'
    }).pipe(
      filter(Boolean),
      switchMap(() => { this.dispatching.set(true); return askAboutEwayBills(this.manifestService.ewayBillWarnings(m.id), this.confirm); }),
      filter(Boolean),
      switchMap(() => changed ? this.persist(m) : of(m)),
      switchMap((saved) => {
        // One label per package: a multi-package shipment leaves only once each package is out-scanned.
        const trackingNumbers = rows.filter((s) => s.status === 'MANIFEST_CREATED').flatMap((s) => {
          const awb = s.trackingNumber ?? s.shipmentNumber;
          const packages = s.numberOfPackages && s.numberOfPackages > 1 ? s.numberOfPackages : 1;
          return packages === 1 || !s.trackingNumber ? [awb] : Array.from({ length: packages }, (_, i) => packageId(awb, i + 1));
        });
        // Already out-scanned ones come back as failures; dispatch itself refuses if any is missing.
        return (trackingNumbers.length ? this.hubOperations.outScan({ manifestId: m.id, hubBranchId: hub, trackingNumbers }) : of([]))
          .pipe(map(() => saved));
      }),
      switchMap((saved) => this.movementService.dispatch({
        manifestId: m.id, vehicleId: saved.vehicleId!, driverName: saved.driverName, driverMobile: saved.driverMobile, hireCharge: saved.hireCharge
      }))
    ).subscribe({
      next: () => {
        this.dispatching.set(false);
        this.closeDispatch();
        this.manifests.update((list) => list.filter((x) => x.id !== m.id));
        this.notify.success(`Manifest ${m.manifestNumber} dispatched.`);
      },
      error: (e: HttpErrorResponse) => {
        this.dispatching.set(false);
        this.notify.error(e.error?.message ?? 'Could not dispatch the manifest.');
        this.reload();
      },
      complete: () => this.dispatching.set(false)
    });
  }

  // ── hired vehicle, as on Manifest Creation ────────────────────────────────
  cancelAddVehicle(): void {
    this.addingVehicle.set(false);
    this.newVehicleNumber.reset('');
    this.newVehicleCharge.reset(null);
    this.newVehicleNote.reset('');
  }

  saveNewVehicle(): void {
    if (this.savingVehicle()) return;
    const number = (this.newVehicleNumber.value ?? '').toUpperCase().replace(/\s+/g, '');
    if (!number) this.newVehicleNumber.setValue('');
    if (this.newVehicleNumber.invalid || this.newVehicleCharge.invalid || this.newVehicleNote.invalid) {
      this.newVehicleNumber.markAsTouched();
      this.newVehicleCharge.markAsTouched();
      return;
    }
    const charge = this.newVehicleCharge.value;
    this.savingVehicle.set(true);
    this.vehicleService.createHired(number, 'OTHER', this.newVehicleNote.value?.trim() || null).subscribe({
      next: (v) => {
        this.savingVehicle.set(false);
        this.hiredVehicleIds.update((s) => new Set([...s, v.id]));
        this.vehicleOptions.update((o) => [...o, { value: v.id, label: `${v.vehicleNumber} — Hired` }]);
        this.c('vehicleId').setValue(v.id);
        this.c('hireCharge').setValue(charge);
        this.cancelAddVehicle();
        this.notify.success(`Vehicle ${v.vehicleNumber} added and selected.`);
      },
      error: (e: HttpErrorResponse) => { this.savingVehicle.set(false); this.notify.error(e.error?.message ?? 'Could not add vehicle.'); }
    });
  }
}
