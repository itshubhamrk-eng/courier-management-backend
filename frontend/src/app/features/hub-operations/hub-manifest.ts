import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, OnInit, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Subscription, of } from 'rxjs';
import { filter, switchMap } from 'rxjs/operators';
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
import { ShipmentService } from '@features/shipment/shipment.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { SelectOption, UiSelect } from '@shared/components/ui-select/ui-select';
import { branchLabel, PICKABLE_BRANCH_TYPES } from '@shared/utils/branch-label.util';
import { HubOperationsService } from './hub-operations.service';

/** Hub Manifest Creation, laid out like Generate DRS: the hub's stock with a scan box on the left,
 *  the manifest being built on the right (branch/hub or vendor, driver, vehicle).
 *  **Create** only makes the manifest; it then shows below as a card until it leaves.
 *  **Edit** loads a card back into the same list and panel; saving sends its whole new state.
 *  **Dispatch** uses the driver and vehicle saved on the card. A hub's manifest may only leave once
 *  every shipment is out-scanned, so this records that for all of them first.
 *  Other branches keep `LoadingSheet`. */
@Component({
  selector: 'app-hub-manifest',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiButton, UiInput, UiLoader, UiSelect],
  template: `
    <div class="page">
      <header class="page__head">
        <div>
          <h1 class="text-h1">Manifest Creation</h1>
          <p class="text-caption">Scan shipments, choose where they go, add driver and vehicle, create.</p>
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
      <div class="desk" #desk>
        <section class="app-card list" aria-label="Shipments at this hub">
          <div class="scanbar">
            <input class="scan" type="text" aria-label="Scan or type shipment number" placeholder="Scan or type shipment no., then Enter" autocomplete="off"
                   [formControl]="scanControl" (keydown.enter)="$event.preventDefault(); onScanEnter()"
                   (keydown.arrowdown)="$event.preventDefault(); moveActive(1)" (keydown.arrowup)="$event.preventDefault(); moveActive(-1)"
                   (keydown.escape)="scanControl.reset('')" />
            <button type="button" class="scan-add" (click)="onScanEnter()">Add</button>
          </div>

          @if (loading()) {
            <app-loader [minHeight]="160" caption="Loading…" />
          } @else {
            @if (loadFailed()) { <p class="warn" role="alert">Shipments could not be loaded. Press Refresh to try again.</p> }
            @if (!shipments().length) {
              @if (!loadFailed()) { <p class="empty">Nothing waiting. Every shipment at this hub is already on a manifest or DRS.</p> }
            } @else {
              <p class="waiting" role="status">{{ scanText().trim() ? visible().length + ' of ' + shipments().length + ' match' : shipments().length + (editing() ? ' shipments' : ' waiting') }}</p>
              @if (!visible().length) { <p class="empty">No waiting shipment matches "{{ scanText().trim() }}". Press Enter to check its status.</p> } @else {
                <div class="tbl__wrap">
                  <table class="tbl">
                    <thead>
                      <tr>
                        <th class="tbl__check"><input type="checkbox" aria-label="Select all shipments" [checked]="allSelected()" (change)="toggleAll($event)" /></th>
                        <th>Shipment</th><th>Receiver</th><th>To city</th>
                        <th class="tbl--right">Qty</th><th class="tbl--right">Actual wt.</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (s of visible(); track s.id; let i = $index) {
                        <tr [class.on]="selectedIds().has(s.id)" [class.active]="i === activeIdx()" (click)="toggleOne(s)">
                          <td class="tbl__check"><input type="checkbox" [attr.aria-label]="'Select ' + s.shipmentNumber" [checked]="selectedIds().has(s.id)" (click)="$event.stopPropagation()" (change)="toggleOne(s)" /></td>
                          <td><strong class="nowrap">{{ s.shipmentNumber }}</strong>@if (fixedStop(s); as stop) { <span class="sub">Next stop: {{ name(stop) }}</span> }</td>
                          <td>{{ s.receiverName }}<span class="sub">{{ s.receiverContact }}</span></td>
                          <td>{{ s.toCity || '—' }}</td>
                          <td class="tbl--right">{{ s.numberOfPackages ?? '—' }}</td>
                          <td class="tbl--right nowrap">{{ s.actualWeight != null ? s.actualWeight + ' kg' : '—' }}</td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              }
            }
          }
        </section>

        <aside class="app-card panel" aria-label="This manifest">
          <form [formGroup]="form" (ngSubmit)="save()" class="df">
            <h2 class="text-h3">{{ editing() ? 'Edit ' + editing()!.manifestNumber : 'This manifest' }}</h2>
            <div class="totals">
              <div><span class="num">{{ selectedIds().size }}</span><span class="sub">shipments</span></div>
              <div><span class="num">{{ totalWeight() }}</span><span class="sub">total weight</span></div>
            </div>
            <div class="dest" role="group" aria-label="Send to">
              <app-select [control]="c('branchId')" label="Branch / hub (optional)" [options]="branchOptions()" placeholder="Select branch" [allowEmpty]="true" emptyLabel="None" />
              <app-select [control]="c('vendorId')" label="Vendor (optional)" [options]="vendorOptions()" placeholder="Select vendor" [allowEmpty]="true" emptyLabel="None" />
              <p class="text-caption" [class.bad]="needDestination()" [attr.role]="needDestination() ? 'alert' : null">Choose a branch or a vendor.</p>
            </div>
            @if (wrongLane().length) {
              <p class="warn warn--panel" role="alert">{{ wrongLane().length }} selected shipment(s) already have another next stop: {{ wrongLaneText() }}. Untick them or change the destination.</p>
            }
            <app-input [control]="c('driverName')" label="Driver name" [required]="true" placeholder="Enter driver name" [maxLength]="120" />
            <app-input [control]="c('driverMobile')" type="tel" label="Driver contact no." [required]="true" placeholder="e.g. 9876543210" [maxLength]="20" />
            <app-select [control]="c('vehicleId')" label="Vehicle *" [options]="vehicleOptions()" placeholder="Select vehicle" />
            @if (needVehicle()) { <p class="text-caption bad" role="alert">Choose a vehicle.</p> }
            @if (addingVehicle()) {
              <div class="newveh" role="group" aria-label="Add vehicle" (keydown.enter)="$event.preventDefault(); saveNewVehicle()">
                <app-input [control]="newVehicleNumber" label="Vehicle no." [required]="true" placeholder="e.g. MH12AB1234" [maxLength]="30" />
                <app-input [control]="newVehicleCharge" type="number" [min]="0" label="Charge (optional)" placeholder="0.00" />
                <app-input [control]="newVehicleNote" label="Description (optional)" placeholder="e.g. owner or vehicle type" [maxLength]="500" />
                <div class="newveh__bar">
                  <app-button variant="stroked" (pressed)="cancelAddVehicle()">Cancel</app-button>
                  <app-button [loading]="savingVehicle()" (pressed)="saveNewVehicle()">Add vehicle</app-button>
                </div>
              </div>
            } @else {
              @if (hiredSelected()) { <app-input [control]="c('hireCharge')" type="number" [min]="0" label="Vehicle charge (optional)" placeholder="0.00" /> }
              @if (canAddVehicle) { <button type="button" class="link" (click)="addingVehicle.set(true)">Vehicle not in list? Add vehicle</button> }
            }
            <app-button class="wide" type="submit" [loading]="saving()" [disabled]="!selectedIds().size || addingVehicle() || !!wrongLane().length">{{ submitLabel() }}</app-button>
            @if (editing()) { <app-button class="wide" variant="stroked" [disabled]="saving()" (pressed)="cancelEdit()">Cancel edit</app-button> }
          </form>
        </aside>
      </div>

      <section aria-label="Manifests ready to dispatch">
        <h2 class="text-h2 ready">Ready to dispatch ({{ manifests().length }})</h2>
        @if (manifestsFailed()) { <p class="warn warn--panel" role="alert">Manifests could not be loaded. Press Refresh to try again.</p> }
        @else if (!manifests().length) { <p class="app-card empty">No manifest is waiting. A manifest you create shows here.</p> }
        <div class="cards">
          @for (m of manifests(); track m.id) {
            <article class="app-card mc" [class.mc--edit]="editing()?.id === m.id" [attr.aria-label]="'Manifest ' + m.manifestNumber">
              <div><strong class="mc__no">{{ m.manifestNumber }}</strong><span class="sub">To {{ name(m.deliveryBranchId) }}</span></div>
              <dl>
                <div><dt>Shipments</dt><dd>{{ m.shipmentCount }}</dd></div>
                <div><dt>Packages</dt><dd>{{ m.totalPackages }}</dd></div>
                <div><dt>Driver</dt><dd>{{ m.driverName || 'Not added' }}@if (m.driverMobile) { <span class="sub">{{ m.driverMobile }}</span> }</dd></div>
                <div><dt>Vehicle</dt><dd>{{ vehicleName(m.vehicleId) }}@if (m.hireCharge != null) { <span class="sub">Charge ₹{{ m.hireCharge }}</span> }</dd></div>
              </dl>
              <div class="mc__bar">
                <app-button variant="stroked" icon="edit" [disabled]="!!dispatchingId() || saving()" (pressed)="edit(m)">Edit</app-button>
                <app-button icon="outbound" [loading]="dispatchingId() === m.id" [disabled]="!!dispatchingId() || editing()?.id === m.id" (pressed)="dispatch(m)">Dispatch</app-button>
              </div>
            </article>
          }
        </div>
      </section>
      }
    </div>
  `,
  styles: [`
    .head-actions { display:flex; flex-wrap:wrap; align-items:flex-end; gap:10px; }
    .desk { display:flex; flex-wrap:wrap; align-items:flex-start; gap:20px; scroll-margin-top:16px; }
    .list { flex:999 1 540px; min-width:0; }
    .panel { flex:1 1 300px; min-width:0; padding:20px; }
    .scanbar { display:flex; gap:8px; padding:16px; }
    .scan { flex:1; min-width:0; height:50px; box-sizing:border-box; padding:0 16px; border:2px solid var(--content-fg); border-radius:var(--r-field); background:var(--surface); font:500 17px var(--font-sans); color:var(--content-fg); }
    .scan::placeholder { color:var(--content-muted); }
    .scan:focus { outline:0; border-color:var(--brand-600); box-shadow:0 0 0 3px var(--brand-100); }
    .scan-add { height:50px; padding:0 22px; border:0; border-radius:var(--r-field); background:var(--content-fg); color:var(--surface); font:600 17px var(--font-sans); cursor:pointer; }
    .sub { display:block; font:400 14px var(--font-sans); color:var(--content-muted); }
    .waiting { margin:0; padding:0 16px 12px; font:400 15px var(--font-sans); color:var(--content-muted); }
    .warn { margin:0 16px 12px; padding:10px 14px; border-radius:var(--r-field); background:var(--warning-bg); color:var(--content-fg); font:500 15px var(--font-sans); }
    .df .warn--panel, .warn--panel { margin:0; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:32px 20px; margin:0; }
    .tbl__wrap { overflow:auto; max-height:640px; border-radius:0 0 var(--r-card) var(--r-card); }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 12px; font:600 14px var(--font-sans); white-space:nowrap; }
    .tbl tbody td { padding:10px 12px; border-top:1px solid var(--surface-border); border-bottom:0; }
    .tbl tbody tr { cursor:pointer; }
    .tbl tbody tr:hover { background:var(--surface-muted); }
    .tbl tbody tr.on { background:var(--surface-muted); background:color-mix(in srgb, var(--brand-600) 8%, var(--surface)); }
    .tbl tbody tr.active { box-shadow:inset 0 0 0 2px var(--brand-600); }
    .tbl .tbl--right { text-align:right; font-variant-numeric:tabular-nums; }
    .tbl__check { width:20px; }
    .tbl__check input { display:block; width:18px; height:18px; margin:0; accent-color:var(--brand-600); cursor:pointer; }
    .nowrap { white-space:nowrap; }
    .df, .dest { display:flex; flex-direction:column; gap:16px; }
    .dest { gap:12px; }
    .df h2, .df p { margin:0; }
    .totals { display:grid; grid-template-columns:1fr 1fr; gap:12px; padding-bottom:16px; border-bottom:1px solid var(--surface-border); }
    .num { display:block; font:700 26px/1.2 var(--font-sans); color:var(--content-fg); font-variant-numeric:tabular-nums; }
    .newveh { display:flex; flex-direction:column; gap:12px; padding:14px; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .newveh__bar { display:flex; flex-wrap:wrap; justify-content:flex-end; gap:8px; }
    .link { align-self:flex-start; margin-top:-8px; padding:6px 0; border:0; background:none; color:var(--link); font:600 15px var(--font-sans); cursor:pointer; text-decoration:underline; }
    .wide { display:block; }
    .wide ::ng-deep .app-btn { width:100%; height:50px; justify-content:center; }
    .bad { color:var(--danger); }
    .ready { margin:8px 0 12px; }
    .cards { display:grid; grid-template-columns:repeat(auto-fill, minmax(min(320px, 100%), 1fr)); gap:16px; }
    .mc { display:flex; flex-direction:column; gap:14px; padding:18px; }
    .mc--edit { outline:2px solid var(--brand-600); }
    .mc__no { font:600 18px var(--font-sans); color:var(--content-fg); }
    .mc dl { display:grid; grid-template-columns:1fr 1fr; gap:12px; margin:0; }
    .mc dt { font:400 14px var(--font-sans); color:var(--content-muted); }
    .mc dd { margin:0; font:500 16px var(--font-sans); color:var(--content-fg); overflow-wrap:anywhere; }
    .mc__bar { display:flex; justify-content:flex-end; gap:8px; margin-top:auto; }
  `]
})
export class HubManifest implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly confirm = inject(DialogService);
  private readonly permissions = inject(PermissionService);
  private readonly masterData = inject(MasterDataService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly manifestService = inject(ManifestService);
  private readonly vehicleService = inject(VehicleService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly hubOperations = inject(HubOperationsService);
  private readonly acting = inject(ActingBranchService);
  private readonly desk = viewChild<ElementRef<HTMLElement>>('desk');

  private readonly branches = signal<{ id: string; type: string; label: string }[]>([]);
  readonly branchesLoaded = signal(false);
  private readonly hubId = computed(() => this.acting.effectiveId());
  readonly isHub = computed(() => this.branches().some((b) => b.id === this.hubId() && b.type === 'HUB'));
  private readonly others = computed(() => this.branches().filter((b) => b.id !== this.hubId()));
  readonly branchOptions = computed<SelectOption[]>(() =>
    // Only CP / Hub destinations are offered (BRANCH offices and vendors are not).
    this.others().filter((b) => PICKABLE_BRANCH_TYPES.includes(b.type)).map((b) => ({ value: b.id, label: b.label })));
  readonly vendorOptions = computed<SelectOption[]>(() =>
    this.others().filter((b) => b.type === 'PICKUP_DELIVERY_PARTNER').map((b) => ({ value: b.id, label: b.label })));

  readonly loading = signal(true);
  readonly loadFailed = signal(false);
  private loadSub: Subscription | null = null;
  readonly shipments = signal<Shipment[]>([]);
  readonly manifests = signal<Manifest[]>([]);
  readonly manifestsFailed = signal(false);
  private manifestsSub: Subscription | null = null;

  readonly scanControl = new FormControl('');
  readonly scanText = signal('');
  readonly activeIdx = signal(-1);
  readonly visible = computed(() => {
    const q = this.scanText().trim().toLowerCase();
    if (!q) return this.shipments();
    return this.shipments().filter((s) => s.shipmentNumber.toLowerCase().includes(q) || (s.trackingNumber ?? '').toLowerCase().includes(q));
  });
  readonly selectedIds = signal<Set<string>>(new Set());
  private readonly selected = computed(() => this.shipments().filter((s) => this.selectedIds().has(s.id)));
  readonly allSelected = computed(() => this.visible().length > 0 && this.visible().every((s) => this.selectedIds().has(s.id)));
  readonly totalWeight = computed(() => {
    const weights = this.selected().map((s) => s.actualWeight);
    if (weights.some((w) => w == null)) return '—';
    return `${weights.reduce<number>((sum, w) => sum + (w ?? 0), 0).toLocaleString('en-IN', { maximumFractionDigits: 3 })} kg`;
  });

  /** The manifest whose card is loaded into the list and panel; null while building a new one. */
  readonly editing = signal<Manifest | null>(null);
  private readonly ownIds = signal<Set<string>>(new Set());
  readonly saving = signal(false);
  readonly dispatchingId = signal<string | null>(null);
  private readonly destination = signal<string | null>(null);
  private readonly submitTried = signal(false);
  readonly needDestination = computed(() => this.submitTried() && !this.destination());
  readonly submitLabel = computed(() => {
    const n = this.selectedIds().size;
    if (!n) return 'Select shipments first';
    return this.editing() ? `Save changes (${n})` : `Create manifest (${n})`;
  });
  /** Ticked shipments that are already routed somewhere other than the chosen destination. */
  readonly wrongLane = computed(() => {
    const to = this.destination();
    return to ? this.selected().filter((s) => { const stop = this.fixedStop(s); return !!stop && stop !== to; }) : [];
  });
  readonly wrongLaneText = computed(() => {
    const numbers = this.wrongLane().map((s) => s.shipmentNumber);
    return numbers.slice(0, 3).join(', ') + (numbers.length > 3 ? ` and ${numbers.length - 3} more` : '');
  });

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
    branchId: [null as string | null],
    vendorId: [null as string | null],
    driverName: ['', [Validators.required, Validators.maxLength(120), Validators.pattern(/\S/)]],
    driverMobile: ['', [Validators.required, Validators.pattern(/^[0-9+\- ]{7,20}$/)]],
    vehicleId: [null as string | null, Validators.required],
    hireCharge: [null as number | null, Validators.min(0)]
  });

  constructor() {
    effect(() => {
      this.hubId();
      if (this.isHub()) untracked(() => { this.clearForm(); this.reload(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Manifest Creation' }]);
    this.scanControl.valueChanges.subscribe((v) => { this.scanText.set(v ?? ''); this.activeIdx.set(-1); });
    // A manifest goes to one place, so choosing a branch clears the vendor and the other way round.
    const pair = (a: string, b: string) => this.c(a).valueChanges.subscribe((v) => {
      if (v) this.c(b).setValue(null);
      this.destination.set(this.c('branchId').value || this.c('vendorId').value || null);
    });
    pair('branchId', 'vendorId');
    pair('vendorId', 'branchId');
    // A charge is agreed for one vehicle; it must not carry over to the next one picked.
    this.c('vehicleId').valueChanges.subscribe((v) => { this.vehicleId.set(v); this.c('hireCharge').reset(null); });
    this.masterData.branchDirectory().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (list) => {
        this.branches.set(list.map((b) => ({ id: b.id, type: b.branchType ?? '', label: `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}` }))
          .sort((a, b) => a.label.localeCompare(b.label)));
        this.branchesLoaded.set(true);
      },
      error: () => this.branchesLoaded.set(true)
    });
    this.vehicleService.list(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe((v) => {
      this.hiredVehicleIds.set(new Set(v.filter((x) => x.hired).map((x) => x.id)));
      this.vehicleOptions.set(v.map((x) => ({ value: x.id, label: x.hired ? `${x.vehicleNumber} — Hired` : x.vehicleNumber })));
    });
    this.destroyRef.onDestroy(() => { this.loadSub?.unsubscribe(); this.manifestsSub?.unsubscribe(); });
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }
  protected name(id: string | null | undefined): string { return this.branches().find((b) => b.id === id)?.label ?? '—'; }
  protected vehicleName(id: string | null | undefined): string {
    if (!id) return 'Not added';
    return this.vehicleOptions().find((o) => o.value === id)?.label ?? 'Inactive vehicle';
  }

  /** Where a shipment in stock must go next (a crossing hop), or null when the hub decides. The
   *  edited manifest's own shipments carry the stop that manifest gave them, so they are free. */
  protected fixedStop(s: Shipment): string | null {
    return this.ownIds().has(s.id) ? null : s.nextLocationId ?? s.deliveryBranchId ?? null;
  }

  reload(): void {
    if (!this.isHub()) return;
    if (this.editing()) this.clearForm();
    this.loadStock([]);
    this.loadManifests();
  }

  /** The hub's stock, below `own`: the shipments of the manifest being edited. */
  private loadStock(own: Shipment[]): void {
    this.loading.set(true);
    this.loadFailed.set(false);
    this.ownIds.set(new Set(own.map((s) => s.id)));
    this.selectedIds.set(new Set(own.map((s) => s.id)));
    this.scanControl.reset('');
    // Dropping the previous load keeps a slow reply for another hub from replacing this list.
    this.loadSub?.unsubscribe();
    this.loadSub = this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.hubId() ?? undefined,
      status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, flowType: 'STANDARD'
    }).subscribe({
      next: (p) => { this.shipments.set([...own, ...p.content]); this.loading.set(false); },
      error: () => { this.shipments.set(own); this.loadFailed.set(true); this.loading.set(false); }
    });
  }

  private loadManifests(): void {
    this.manifestsSub?.unsubscribe();
    this.manifestsSub = this.manifestService.list({
      page: 0, size: ALL_ROWS, status: 'CREATED', bookingBranchId: this.hubId() ?? undefined, sort: 'createdAt,desc', flowType: 'STANDARD'
    }).subscribe({
      next: (p) => { this.manifests.set(p.content.filter((m) => m.deliveryMode === 'BRANCH_DELIVERY')); this.manifestsFailed.set(false); },
      error: () => { this.manifests.set([]); this.manifestsFailed.set(true); }
    });
  }

  // ── picking shipments, as on Generate DRS ─────────────────────────────────
  toggleOne(s: Shipment): void {
    if (this.scanText().trim() && !this.selectedIds().has(s.id)) { this.pick(s); return; }
    const next = new Set(this.selectedIds());
    if (next.has(s.id)) next.delete(s.id); else next.add(s.id);
    this.selectedIds.set(next);
  }

  toggleAll(event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    const next = new Set(this.selectedIds());
    this.visible().forEach((s) => checked ? next.add(s.id) : next.delete(s.id));
    this.selectedIds.set(next);
  }

  moveActive(delta: number): void {
    const n = this.visible().length;
    if (!n || !this.scanText().trim()) return;
    this.activeIdx.set(this.activeIdx() < 0 ? (delta > 0 ? 0 : n - 1) : (this.activeIdx() + delta + n) % n);
  }

  /** A scanned shipment is ticked and moved to the top, so the latest scan is always in view. */
  pick(s: Shipment): void {
    if (this.selectedIds().has(s.id)) this.notify.info(`${s.shipmentNumber} is already on this manifest.`);
    else this.notify.success(`${s.shipmentNumber} added to manifest.`);
    this.selectedIds.update((set) => new Set([...set, s.id]));
    this.shipments.update((rows) => [s, ...rows.filter((r) => r.id !== s.id)]);
    this.scanControl.reset('');
  }

  /** Enter: the highlighted row; else an exact number; else a lone partial match; else say why not. */
  onScanEnter(): void {
    const n = (this.scanControl.value ?? '').trim();
    if (!n || this.loading()) return;
    const q = n.toLowerCase();
    const rows = this.visible();
    const hit = rows[this.activeIdx()]
      ?? rows.find((s) => s.shipmentNumber.toLowerCase() === q || (s.trackingNumber ?? '').toLowerCase() === q)
      ?? (rows.length === 1 ? rows[0] : undefined);
    if (hit) { this.pick(hit); return; }
    if (rows.length) { this.notify.info(`${rows.length} shipments match "${n}". Pick one from the list.`); return; }
    this.shipmentService.getByTrackingNumber(n).subscribe({
      next: (s) => this.notify.error(`${s.shipmentNumber} is ${String(s.status).split('_').join(' ').toLowerCase()} and not waiting at this hub.`),
      error: () => this.notify.error(`No shipment found for "${n}".`)
    });
    this.scanControl.reset('');
  }

  // ── vehicle ───────────────────────────────────────────────────────────────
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

  // ── create / edit / dispatch ──────────────────────────────────────────────
  save(): void {
    const hub = this.hubId();
    const to = this.destination();
    this.submitTried.set(true);
    if (this.form.invalid || !to) this.form.markAllAsTouched();
    if (this.form.invalid || !to || !hub || this.saving() || !this.selectedIds().size || this.wrongLane().length) return;
    const v = this.form.getRawValue();
    const body = {
      deliveryBranchId: to,
      shipmentIds: [...this.selectedIds()],
      driverName: String(v.driverName).trim(),
      driverMobile: String(v.driverMobile).trim(),
      vehicleId: v.vehicleId as string,
      hireCharge: this.hiredSelected() ? v.hireCharge : null
    };
    const editing = this.editing();
    this.saving.set(true);
    (editing
      ? this.manifestService.update(editing.id, { ...body, version: editing.version })
      : this.manifestService.create({
          ...body, bookingBranchId: hub, deliveryMode: 'BRANCH_DELIVERY', destinationCity: null,
          hubTransfer: this.branches().some((b) => b.id === to && b.type === 'HUB')
        })
    ).subscribe({
      next: (m) => {
        this.saving.set(false);
        this.notify.success(`Manifest ${m.manifestNumber} ${editing ? 'saved' : 'created'}.`);
        this.clearForm();
        this.reload();
      },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the manifest.'); }
    });
  }

  edit(m: Manifest): void {
    this.manifestService.shipments(m.id).subscribe({
      next: (rows) => {
        this.clearForm();
        this.editing.set(m);
        const vendor = this.vendorOptions().some((o) => o.value === m.deliveryBranchId);
        this.c(vendor ? 'vendorId' : 'branchId').setValue(m.deliveryBranchId);
        // A vehicle made inactive since is not in the list, so it has to be chosen again.
        const vehicle = this.vehicleOptions().some((o) => o.value === m.vehicleId) ? m.vehicleId : null;
        this.c('vehicleId').setValue(vehicle);
        this.form.patchValue({ driverName: m.driverName ?? '', driverMobile: m.driverMobile ?? '', hireCharge: vehicle ? m.hireCharge ?? null : null });
        this.loadStock(rows.filter((s) => s.status === 'MANIFEST_CREATED'));
        this.desk()?.nativeElement.scrollIntoView?.({ behavior: 'smooth', block: 'start' });
      },
      error: (e: HttpErrorResponse) => this.notify.error(e.error?.message ?? 'Could not open the manifest.')
    });
  }

  cancelEdit(): void {
    this.clearForm();
    this.loadStock([]);
  }

  private clearForm(): void {
    this.editing.set(null);
    this.form.reset();
    this.submitTried.set(false);
    this.cancelAddVehicle();
  }

  dispatch(m: Manifest): void {
    const hub = this.hubId();
    if (!hub || this.dispatchingId()) return;
    if (!m.driverName || !m.vehicleId) {
      this.notify.info('Add the driver and vehicle first.');
      this.edit(m);
      return;
    }
    const { vehicleId, driverName, driverMobile, hireCharge } = m;
    this.confirm.confirm({
      title: `Dispatch ${m.manifestNumber}?`,
      message: `${m.shipmentCount} shipment(s) leave for ${this.name(m.deliveryBranchId)} with ${driverName}, ${this.vehicleName(vehicleId)}. All of them are marked out-scanned. It cannot be edited afterwards.`,
      confirmLabel: 'Dispatch'
    }).pipe(
      filter(Boolean),
      switchMap(() => { this.dispatchingId.set(m.id); return this.manifestService.shipments(m.id); }),
      switchMap((rows) => {
        const trackingNumbers = rows.filter((s) => s.status === 'MANIFEST_CREATED').map((s) => s.trackingNumber ?? s.shipmentNumber);
        // Already out-scanned ones come back as failures; dispatch itself refuses if any is missing.
        return trackingNumbers.length ? this.hubOperations.outScan({ manifestId: m.id, hubBranchId: hub, trackingNumbers }) : of([]);
      }),
      switchMap(() => this.movementService.dispatch({ manifestId: m.id, vehicleId: vehicleId!, driverName, driverMobile, hireCharge }))
    ).subscribe({
      next: () => {
        this.dispatchingId.set(null);
        this.manifests.update((list) => list.filter((x) => x.id !== m.id));
        this.notify.success(`Manifest ${m.manifestNumber} dispatched.`);
      },
      error: (e: HttpErrorResponse) => {
        this.dispatchingId.set(null);
        this.notify.error(e.error?.message ?? 'Could not dispatch the manifest.');
        this.loadManifests();
      }
    });
  }
}
