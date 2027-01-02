import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, OnInit, computed, effect, inject, signal, untracked, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ScrollEndDirective } from '@shared/directives/scroll-end.directive';
import { PENDING_PAGE_SIZE, nextShownCount } from '@features/shipment-movement/pending-manifest-filter.util';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Subscription, of } from 'rxjs';
import { switchMap } from 'rxjs/operators';
import { ALL_ROWS } from '@core/models/page.model';
import { DispatchManifestResponse, Manifest, Shipment } from '@core/models/shipment.model';
import { AppRole } from '@core/models/role.model';
import { PermissionService } from '@core/auth/permission.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { askAboutEwayBills } from '@shared/utils/eway-bill-warning.util';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { SelectOption, UiSelect } from '@shared/components/ui-select/ui-select';
import { ScannedPackages, markShipmentReceived, packageCount, recordPackageScan } from '@features/shipment-movement/package-scan.util';
import { branchLabel } from '@shared/utils/branch-label.util';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { formProblems, notFoundOr, withReason } from '@shared/utils/error-reason.util';

/** Now as a `datetime-local` value (local time, minutes). */
function nowLocalDateTime(): string {
  const d = new Date();
  d.setMinutes(d.getMinutes() - d.getTimezoneOffset());
  return d.toISOString().slice(0, 16);
}

/** A typed amount, or null when blank. */
function num(v: unknown): number | null {
  return v === null || v === undefined || v === '' ? null : Number(v);
}

/** Send To tag shown after each destination's name. */
const DESTINATION_KIND: Record<string, string> = { HUB: 'Hub', CP: 'CP', BRANCH: 'Branch', PICKUP_DELIVERY_PARTNER: 'Vendor' };

/** Hub Manifest Creation, laid out like Generate DRS: the hub's stock with a scan box on the left,
 *  the manifest being built on the right (Send To hub, branch or vendor, then driver, vehicle and
 *  trip charges). Every package label is scanned: a shipment joins only once all its parcels are.
 *  **Create & Dispatch** (owner, 2027-01-02) makes the manifest (`POST /manifests`, with driver and
 *  vehicle) and dispatches it at once (`POST /shipment-movement/dispatch`); no out-scan. If the
 *  dispatch fails the manifest stays Created and is finished on Manifest Dispatch
 *  (`HubManifestDispatch`) or Manifest Finalization. Manifest Dispatch's **Edit shipments** opens one here (`?edit=<id>`): it loads
 *  back into the same list and panel, and saving sends its whole new state and returns there.
 *  **Pickup to my hub** brings parcels booked at a customer to this hub: the server dispatches it
 *  at once, vehicle and driver are optional, and it is received on Manifest Receive.
 *  Other branches keep `LoadingSheet`. */
@Component({
  selector: 'app-hub-manifest',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiAutocomplete, UiButton, UiInput, UiLoader, UiSelect, ScrollEndDirective],
  template: `
    <div class="page">
      <header class="page__head">
        <div>
          <h1 class="text-h1">Manifest Creation</h1>
          <p class="text-caption">{{ pickup() ? 'Scan every package label, then create. The pickup manifest is dispatched at once.' : 'Scan every package label, choose where they go, add driver and vehicle, then Create & Dispatch.' }}</p>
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
      @if (!editing()) {
        <div class="types" role="group" aria-label="Manifest type">
          @for (t of types; track t.label) {
            <button type="button" class="type" [class.type--on]="pickup() === t.pickup" [attr.aria-pressed]="pickup() === t.pickup"
                    [disabled]="saving()" (click)="setPickup(t.pickup)">{{ t.label }}</button>
          }
        </div>
      }
      <div class="desk" #desk>
        <section class="app-card list" aria-label="Shipments at this hub">
          <div class="scanbar">
            <input class="scan" type="text" aria-label="Scan package label" placeholder="Scan each package label, then Enter" autocomplete="off"
                   [formControl]="scanControl" (keydown.enter)="$event.preventDefault(); onScanEnter()"
                   (keydown.arrowdown)="$event.preventDefault(); moveActive(1)" (keydown.arrowup)="$event.preventDefault(); moveActive(-1)"
                   (keydown.escape)="scanControl.reset('')" />
            <button type="button" class="scan-add" (click)="onScanEnter()">Add</button>
          </div>
          @if (fromOptions().length > 1) {
            <div class="frombar">
              <app-select [control]="fromBranchControl" [options]="fromOptions()" label="From branch"
                          [allowEmpty]="true" emptyLabel="All branches" placeholder="All branches" />
            </div>
          }

          @if (loading()) {
            <app-loader [minHeight]="160" caption="Loading…" />
          } @else {
            @if (loadFailed()) { <p class="warn" role="alert">Shipments could not be loaded. Press Refresh to try again.</p> }
            @if (!shipments().length) {
              @if (!loadFailed()) { <p class="empty">{{ pickup() ? 'No parcel is waiting at a customer.' : 'Nothing waiting. Every shipment at this hub is already on a manifest or DRS.' }}</p> }
            } @else {
              <p class="waiting" role="status">{{ (scanText().trim() || fromBranchId()) ? visible().length + ' of ' + shipments().length + ' match' : shipments().length + (editing() ? ' shipments' : ' waiting') }}</p>
              @if (!visible().length) { <p class="empty">{{ scanText().trim() ? 'No waiting shipment matches "' + scanText().trim() + '". Press Enter to check its status.' : 'No waiting shipment from this branch.' }}</p> } @else {
                <div class="tbl__wrap">
                  <table class="tbl">
                    <thead>
                      <tr>
                        <th class="tbl__check"><span class="sr-only">On manifest</span></th>
                        <th>Shipment</th><th>Receiver</th><th>To city</th>
                        <th class="tbl--right">Scanned</th><th class="tbl--right">Actual wt.</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (s of paged(); track s.id; let i = $index) {
                        <tr [class.on]="selectedIds().has(s.id)" [class.active]="i === activeIdx()" (click)="toggleOne(s)">
                          <td class="tbl__check"><input type="checkbox" [attr.aria-label]="(selectedIds().has(s.id) ? 'Take off ' : 'Scan labels to add ') + s.shipmentNumber" [checked]="selectedIds().has(s.id)" (click)="$event.preventDefault(); $event.stopPropagation(); toggleOne(s)" /></td>
                          <td><strong class="nowrap">{{ s.shipmentNumber }}</strong>@if (fixedStop(s); as stop) { <span class="sub">Next stop: {{ name(stop) }}</span> }</td>
                          <td>{{ s.receiverName }}<span class="sub">{{ s.receiverContact }}</span></td>
                          <td>{{ s.toCity || '—' }}</td>
                          <td class="tbl--right nowrap">{{ progress(s) }}</td>
                          <td class="tbl--right nowrap">{{ s.actualWeight != null ? s.actualWeight + ' kg' : '—' }}</td>
                        </tr>
                      }
                    </tbody>
                  </table>
                  @if (paged().length < visible().length) {
                    <!-- Re-created after each page so it fires again if it is still in view. -->
                    @for (k of [shownCount()]; track k) { <div class="end" (appScrollEnd)="showMore()"></div> }
                    <div class="more">
                      <span class="text-caption">Showing {{ paged().length }} of {{ visible().length }}</span>
                      <app-button variant="stroked" icon="expand_more" (pressed)="showMore()">Show more</app-button>
                    </div>
                  }
                </div>
              }
            }
          }
        </section>

        <aside class="app-card panel" aria-label="This manifest">
          @if (result(); as r) {
            <div class="done" role="status" aria-label="Dispatched manifest">
              <p><strong>{{ r.manifestNumber }}</strong> dispatched</p>
              <p class="sub">{{ r.shipmentCount }} shipment(s) · {{ r.vehicle }} · {{ r.driverName || '—' }}</p>
              <div class="done__bar">
                <app-button icon="print" (pressed)="printResult()">Print manifest</app-button>
                <app-button variant="stroked" (pressed)="result.set(null)">Close</app-button>
              </div>
            </div>
          }
          <form [formGroup]="form" (ngSubmit)="save()" class="df">
            <h2 class="text-h3">{{ editing() ? 'Edit ' + editing()!.manifestNumber : 'This manifest' }}</h2>
            <div class="totals">
              <div><span class="num">{{ selectedIds().size }}</span><span class="sub">shipments</span></div>
              <div><span class="num">{{ totalWeight() }}</span><span class="sub">total weight</span></div>
            </div>
            @if (pickup()) {
              <p class="to">To: <strong>{{ hubName() }}</strong></p>
              <div class="dest" role="group" aria-label="Vehicle and driver" [formGroup]="pickupForm">
                <app-select [control]="pc('vehicleId')" label="Vehicle (optional)" [options]="vehicleOptions()" [allowEmpty]="true" emptyLabel="No vehicle" placeholder="No vehicle" />
                <app-input [control]="pc('driverName')" label="Driver name (optional)" [maxLength]="120" />
                <app-input [control]="pc('driverMobile')" type="tel" [mobile]="true" label="Driver contact no. (optional)" placeholder="e.g. 9876543210" />
              </div>
            } @else {
              <div class="dest" role="group" aria-label="Send to">
                <app-autocomplete [control]="c('branchId')" label="Delivery Vendor *" [options]="destinationOptions()" placeholder="Search hub, branch or vendor…" />
                @if (needDestination()) { <p class="text-caption bad" role="alert">Choose a hub, branch or vendor.</p> }
              </div>
              @if (!editing()) {
                <div class="dest" role="group" aria-label="Vehicle and driver" [formGroup]="dispatchForm">
                  <app-input [control]="dc('driverName')" label="Driver name" [required]="true" placeholder="Enter driver name" [maxLength]="120" />
                  <app-input [control]="dc('driverMobile')" type="tel" [mobile]="true" label="Driver contact no." [required]="true" placeholder="e.g. 9876543210" />
                  <div>
                    <app-select [control]="dc('vehicleId')" label="Vehicle *" [options]="vehicleOptions()" placeholder="Select vehicle" />
                    @if (needVehicle()) { <p class="text-caption bad" role="alert">Choose a vehicle.</p> }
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
                  @if (hiredSelected() && !addingVehicle()) {
                    <app-input [control]="dc('hireCharge')" type="number" [min]="0" label="Vehicle hire charge" placeholder="0.00" />
                  }
                  <label class="fld"><span class="fld__l">Departure time</span>
                    <input class="fld__i" type="datetime-local" aria-label="Departure time" [formControl]="dc('departureTime')" /></label>
                  <div class="grid2">
                    <app-input [control]="dc('fuelCost')" type="number" [min]="0" label="Fuel cost" placeholder="0.00" />
                    <app-input [control]="dc('driverAdvance')" type="number" [min]="0" label="Driver advance" placeholder="0.00" />
                    <app-input [control]="dc('tollAmount')" type="number" [min]="0" label="Toll" placeholder="0.00" />
                    <app-input [control]="dc('otherAmount')" type="number" [min]="0" label="Other amount" placeholder="0.00" />
                  </div>
                </div>
              }
            }
            @if (wrongLane().length) {
              <p class="warn warn--panel" role="alert">{{ wrongLane().length }} selected shipment(s) already have another next stop: {{ wrongLaneText() }}. Untick them or change the destination.</p>
            }
            <app-button class="wide" type="submit" [icon]="editing() || pickup() ? null : 'outbound'" [loading]="saving()">{{ submitLabel() }}</app-button>
            @if (editing()) { <app-button class="wide" variant="stroked" [disabled]="saving()" (pressed)="cancelEdit()">Cancel edit</app-button> }
          </form>
        </aside>
      </div>

      }
    </div>
  `,
  styles: [`
    .head-actions { display:flex; flex-wrap:wrap; align-items:flex-end; gap:10px; }
    .types { display:flex; flex-wrap:wrap; gap:8px; margin-bottom:16px; }
    .type { height:42px; padding:0 18px; border:1px solid var(--surface-border); border-radius:var(--r-pill); background:var(--surface); color:var(--content-fg); font:600 15px var(--font-sans); cursor:pointer; }
    .type--on { background:var(--content-fg); border-color:var(--content-fg); color:var(--surface); }
    .desk { display:flex; flex-wrap:wrap; align-items:flex-start; gap:20px; scroll-margin-top:16px; }
    .list { flex:999 1 540px; min-width:0; }
    .panel { flex:1 1 300px; min-width:0; padding:20px; }
    .scanbar { display:flex; gap:8px; padding:16px; }
    .scan { flex:1; min-width:0; height:50px; box-sizing:border-box; padding:0 16px; border:2px solid var(--content-fg); border-radius:var(--r-field); background:var(--surface); font:500 17px var(--font-sans); color:var(--content-fg); }
    .scan::placeholder { color:var(--content-muted); }
    .scan:focus { outline:0; border-color:var(--brand-600); box-shadow:0 0 0 3px var(--brand-100); }
    .scan-add { height:50px; padding:0 22px; border:0; border-radius:var(--r-field); background:var(--content-fg); color:var(--surface); font:600 17px var(--font-sans); cursor:pointer; }
    .frombar { padding:0 16px 12px; max-width:340px; }
    .end { height:1px; }
    .more { display:flex; flex-direction:column; align-items:center; gap:8px; padding:12px 0; }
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
    .bad { color:var(--danger); margin:4px 0 0; }
    .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:12px; }
    .fld { display:flex; flex-direction:column; gap:6px; }
    .fld__l { font:600 14px var(--font-sans); color:var(--content-fg); }
    .fld__i { height:46px; box-sizing:border-box; padding:0 12px; border:1px solid var(--surface-border); border-radius:var(--r-field); background:var(--surface); font:400 16px var(--font-sans); color:var(--content-fg); }
    .done { display:flex; flex-direction:column; gap:6px; margin-bottom:16px; padding:14px; border-radius:var(--r-field); background:var(--success-bg, #e7f6ec); }
    .done p { margin:0; font:400 16px var(--font-sans); }
    .done__bar { display:flex; flex-wrap:wrap; gap:8px; margin-top:6px; }
  `]
})
export class HubManifest implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly masterData = inject(MasterDataService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly manifestService = inject(ManifestService);
  private readonly vehicleService = inject(VehicleService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly dialogs = inject(DialogService);
  private readonly permissions = inject(PermissionService);
  private readonly acting = inject(ActingBranchService);
  private readonly desk = viewChild<ElementRef<HTMLElement>>('desk');

  private readonly branches = signal<{ id: string; type: string; label: string }[]>([]);
  readonly branchesLoaded = signal(false);
  private readonly hubId = computed(() => this.acting.effectiveId());
  readonly isHub = computed(() => this.branches().some((b) => b.id === this.hubId() && b.type === 'HUB'));
  private readonly others = computed(() => this.branches().filter((b) => b.id !== this.hubId()));
  /** One Send To list: every other hub, CP, branch and vendor, each tagged with its kind. */
  readonly destinationOptions = computed<SelectOption[]>(() =>
    this.others().map((b) => ({ value: b.id, label: `${b.label} · ${DESTINATION_KIND[b.type] ?? 'Branch'}` })));

  /** "Pickup to my hub": parcels still at the customer, sent to this hub itself. */
  readonly pickup = signal(false);
  protected readonly types = [{ pickup: false, label: 'Regular manifest' }, { pickup: true, label: 'Pickup to my hub' }];
  protected readonly hubName = computed(() => this.name(this.hubId()));
  protected readonly vehicleOptions = signal<SelectOption[]>([]);

  readonly loading = signal(true);
  readonly loadFailed = signal(false);
  private loadSub: Subscription | null = null;
  readonly shipments = signal<Shipment[]>([]);

  readonly scanControl = new FormControl('');
  readonly scanText = signal('');
  readonly activeIdx = signal(-1);
  /** Narrows the waiting shipments to those booked at one branch. */
  readonly fromBranchControl = new FormControl<string | null>(null);
  readonly fromBranchId = toSignal(this.fromBranchControl.valueChanges, { initialValue: null });
  /** One option per booking branch of a waiting shipment, in list order. */
  readonly fromOptions = computed((): SelectOption[] => {
    const seen = new Set<string>();
    return this.shipments().map((s) => s.bookingBranchId)
      .filter((id): id is string => !!id && !seen.has(id) && !!seen.add(id))
      .map((id) => ({ value: id, label: this.name(id).split(' · ')[0] }));
  });
  readonly visible = computed(() => {
    const q = this.scanText().trim().toLowerCase();
    const from = this.fromBranchId();
    return this.shipments().filter((s) => (!from || s.bookingBranchId === from)
      && (!q || s.shipmentNumber.toLowerCase().includes(q) || (s.trackingNumber ?? '').toLowerCase().includes(q)));
  });
  /** Rows shown so far: 20, then 20 more each time the table is scrolled to its end. */
  readonly shownCount = signal(PENDING_PAGE_SIZE);
  readonly paged = computed(() => this.visible().slice(0, this.shownCount()));
  showMore(): void { this.shownCount.update((n) => nextShownCount(n, this.visible().length)); }

  readonly selectedIds = signal<Set<string>>(new Set());
  private readonly selected = computed(() => this.shipments().filter((s) => this.selectedIds().has(s.id)));
  /** Scanned package numbers per tracking number; a shipment is selected once all are in. */
  readonly scanned = signal<ScannedPackages>(new Map());
  readonly totalWeight = computed(() => {
    const weights = this.selected().map((s) => s.actualWeight);
    if (weights.some((w) => w == null)) return '—';
    return `${weights.reduce<number>((sum, w) => sum + (w ?? 0), 0).toLocaleString('en-IN', { maximumFractionDigits: 3 })} kg`;
  });

  /** The manifest whose card is loaded into the list and panel; null while building a new one. */
  readonly editing = signal<Manifest | null>(null);
  private readonly ownIds = signal<Set<string>>(new Set());
  readonly saving = signal(false);
  private readonly destination = signal<string | null>(null);
  private readonly submitTried = signal(false);
  readonly needDestination = computed(() => this.submitTried() && !this.destination());
  readonly submitLabel = computed(() => {
    const n = this.selectedIds().size;
    if (!n) return 'Select shipments first';
    if (this.editing()) return `Save changes (${n})`;
    return this.pickup() ? `Create manifest (${n})` : `Create & Dispatch (${n})`;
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

  readonly form: FormGroup = this.fb.group({
    branchId: [null as string | null]
  });
  /** Trip details of a regular manifest: the same fields as Manifest Finalization's dispatch. */
  readonly dispatchForm: FormGroup = this.fb.group({
    driverName: ['', [Validators.required, Validators.maxLength(120), Validators.pattern(/\S/)]],
    driverMobile: ['', [Validators.required, Validators.pattern(/^[0-9+\- ]{7,20}$/)]],
    vehicleId: [null as string | null, Validators.required],
    hireCharge: [null as number | null, Validators.min(0)],
    departureTime: [nowLocalDateTime() as string | null],
    fuelCost: [null as number | null, Validators.min(0)],
    driverAdvance: [null as number | null, Validators.min(0)],
    tollAmount: [null as number | null, Validators.min(0)],
    otherAmount: [null as number | null, Validators.min(0)]
  });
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
  /** The manifest just made and dispatched, shown with its Print button. */
  readonly result = signal<{ manifestNumber: string; shipmentCount: number; vehicle: string; driverName: string | null } | null>(null);

  /** Vehicle details of a pickup manifest, all optional. */
  readonly pickupForm: FormGroup = this.fb.group({
    vehicleId: [null as string | null],
    driverName: [null as string | null, Validators.maxLength(120)],
    driverMobile: [null as string | null, Validators.pattern(/^[0-9+\- ]{7,20}$/)]
  });

  constructor() {
    effect(() => {
      this.hubId();
      if (this.isHub()) untracked(() => { this.clearForm(); this.reload(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Manifest Creation' }]);
    // A new search or From branch starts the list from its first 20 again.
    this.scanControl.valueChanges.subscribe((v) => { this.scanText.set(v ?? ''); this.activeIdx.set(-1); this.shownCount.set(PENDING_PAGE_SIZE); });
    this.fromBranchControl.valueChanges.subscribe(() => { this.activeIdx.set(-1); this.shownCount.set(PENDING_PAGE_SIZE); });
    this.c('branchId').valueChanges.subscribe((v) => this.destination.set(v || null));
    // A charge is agreed for one vehicle; it must not carry over to the next one picked.
    this.dc('vehicleId').valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((v) => {
      if (v !== this.vehicleId()) this.dc('hireCharge').reset(null);
      this.vehicleId.set(v);
    });
    this.vehicleService.list(true).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (v) => {
        this.hiredVehicleIds.set(new Set(v.filter((x) => x.hired).map((x) => x.id)));
        this.vehicleOptions.set(v.map((x) => ({ value: x.id, label: x.hired ? `${x.vehicleNumber} — Hired` : x.vehicleNumber })));
      },
      error: () => undefined
    });
    this.masterData.branchDirectory().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (list) => {
        this.branches.set(list.map((b) => ({ id: b.id, type: b.branchType ?? '', label: `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}` }))
          .sort((a, b) => a.label.localeCompare(b.label)));
        this.branchesLoaded.set(true);
      },
      error: () => this.branchesLoaded.set(true)
    });
    this.destroyRef.onDestroy(() => this.loadSub?.unsubscribe());
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }
  protected pc(name: string): FormControl { return this.pickupForm.get(name) as FormControl; }
  protected dc(name: string): FormControl { return this.dispatchForm.get(name) as FormControl; }
  protected name(id: string | null | undefined): string { return this.branches().find((b) => b.id === id)?.label ?? '—'; }
  /** Where a shipment in stock must go next (a crossing hop), or null when the hub decides. The
   *  edited manifest's own shipments carry the stop that manifest gave them, so they are free. */
  protected fixedStop(s: Shipment): string | null {
    return this.pickup() || this.ownIds().has(s.id) ? null : s.nextLocationId ?? s.deliveryBranchId ?? null;
  }

  /** Switching type starts a new manifest from that type's own stock. */
  setPickup(on: boolean): void {
    if (on === this.pickup()) return;
    this.pickup.set(on);
    this.clearForm();
    // The other type's booking branches differ, and with one left the dropdown is hidden.
    this.fromBranchControl.reset(null);
    this.loadStock([]);
  }

  reload(): void {
    if (!this.isHub()) return;
    if (this.editing()) this.clearForm();
    // Opened from Manifest Dispatch's Edit shipments: load that manifest into the panel.
    const editId = this.route.snapshot.queryParamMap.get('edit');
    if (editId) {
      this.manifestService.get(editId).subscribe({
        next: (m) => m.status === 'CREATED' ? this.edit(m) : this.loadStock([]),
        error: (err: unknown) => { this.notify.error(withReason('Could not open the manifest.', err)); this.loadStock([]); }
      });
      return;
    }
    this.loadStock([]);
  }

  /** The hub's stock, below `own`: the shipments of the manifest being edited. */
  private loadStock(own: Shipment[]): void {
    this.loading.set(true);
    this.loadFailed.set(false);
    this.ownIds.set(new Set(own.map((s) => s.id)));
    this.selectedIds.set(new Set(own.map((s) => s.id)));
    this.scanned.set(own.reduce<ScannedPackages>((m, s) => markShipmentReceived(m, s, true), new Map()));
    this.scanControl.reset('');
    // Dropping the previous load keeps a slow reply for another hub from replacing this list.
    this.loadSub?.unsubscribe();
    const hub = this.hubId() ?? undefined;
    this.loadSub = this.shipmentService.list({
      page: 0, size: ALL_ROWS, flowType: 'STANDARD',
      ...(this.pickup()
        // Held at this hub: its own customer bookings, and those it booked on behalf of a branch.
        ? { awaitingPickup: true, status: 'BOOKED', currentLocationId: hub }
        : { awaitingPickup: false, status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, currentLocationId: hub })
    }).subscribe({
      next: (p) => { this.shipments.set([...own, ...p.content]); this.loading.set(false); },
      error: () => { this.shipments.set(own); this.loadFailed.set(true); this.loading.set(false); }
    });
  }

  // ── picking shipments: every package label is scanned ───────────────────
  /** Parcels scanned of the shipment's total, e.g. "2/3". */
  progress(s: Shipment): string {
    return `${this.scanned().get(s.trackingNumber)?.size ?? 0}/${packageCount(s)}`;
  }

  /** A click only takes a shipment off; adding one needs its labels scanned. */
  toggleOne(s: Shipment): void {
    if (!this.selectedIds().has(s.id)) {
      this.notify.info(`Scan the package label${packageCount(s) > 1 ? 's' : ''} of ${s.shipmentNumber} to add it.`);
      return;
    }
    this.selectedIds.update((set) => { const next = new Set(set); next.delete(s.id); return next; });
    this.scanned.set(markShipmentReceived(this.scanned(), s, false));
  }

  moveActive(delta: number): void {
    const n = this.visible().length;
    if (!n || !this.scanText().trim()) return;
    this.activeIdx.set(this.activeIdx() < 0 ? (delta > 0 ? 0 : n - 1) : (this.activeIdx() + delta + n) % n);
    // Keep the highlighted row on screen even when it is past the rows shown so far.
    if (this.activeIdx() >= this.shownCount()) this.shownCount.set(this.activeIdx() + 1);
  }

  /** Every parcel is in: tick the shipment and move it to the top, so the latest is in view. */
  private pick(s: Shipment): void {
    if (this.selectedIds().has(s.id)) this.notify.info(`${s.shipmentNumber} is already on this manifest.`);
    else this.notify.success(`${s.shipmentNumber} added to manifest.`);
    this.scanned.set(markShipmentReceived(this.scanned(), s, true));
    this.selectedIds.update((set) => new Set([...set, s.id]));
    this.toTop(s);
  }

  private toTop(s: Shipment): void {
    this.shipments.update((rows) => [s, ...rows.filter((r) => r.id !== s.id)]);
  }

  /** Enter: a package label (or a one-parcel shipment's number); else the highlighted or lone
   *  matching row; else say why not. */
  onScanEnter(): void {
    const n = (this.scanControl.value ?? '').trim();
    if (!n || this.loading()) return;
    const r = recordPackageScan(this.shipments(), this.scanned(), n);
    const s = this.shipments().find((x) => x.trackingNumber === r.trackingNumber);
    switch (r.outcome) {
      case 'added': {
        this.scanned.set(r.scanned);
        const got = r.scanned.get(s!.trackingNumber)?.size ?? 0;
        if (got === packageCount(s!)) this.pick(s!);
        else { this.notify.info(`${s!.shipmentNumber}: ${got} of ${packageCount(s!)} parcels scanned.`); this.toTop(s!); }
        break;
      }
      case 'duplicate': this.notify.info(`Parcel ${r.packageNo} of ${s!.shipmentNumber} is already scanned.`); break;
      case 'out-of-range': this.notify.error(`${s!.shipmentNumber} has only ${packageCount(s!)} parcel(s).`); break;
      case 'scan-package-label': this.notify.error(`${s!.shipmentNumber} has ${packageCount(s!)} parcels — scan each package label.`); break;
      default: { this.pickTyped(n); return; }
    }
    this.scanControl.reset('');
  }

  /** Not a label of a shipment in stock: the highlighted or lone matching row, else why not. */
  private pickTyped(n: string): void {
    const rows = this.visible();
    const hit = rows[this.activeIdx()] ?? (rows.length === 1 ? rows[0] : undefined);
    if (hit && packageCount(hit) > 1) { this.notify.error(`${hit.shipmentNumber} has ${packageCount(hit)} parcels — scan each package label.`); this.scanControl.reset(''); return; }
    if (hit) { this.pick(hit); this.scanControl.reset(''); return; }
    if (rows.length) { this.notify.info(`${rows.length} shipments match "${n}". Pick one from the list.`); return; }
    this.shipmentService.getByTrackingNumber(n).subscribe({
      next: (s) => this.notify.error(`${s.shipmentNumber} is ${String(s.status).split('_').join(' ').toLowerCase()} and not waiting ${this.pickup() ? 'for pickup' : 'at this hub'}.`),
      error: (err: unknown) => this.notify.error(notFoundOr(`No shipment found for "${n}".`, err))
    });
    this.scanControl.reset('');
  }

  // ── create / edit / dispatch ──────────────────────────────────────────────
  save(): void {
    const hub = this.hubId();
    if (this.pickup()) { this.createPickup(); return; }
    const to = this.destination();
    const editing = this.editing();
    this.submitTried.set(true);
    if (this.form.invalid || !to) this.form.markAllAsTouched();
    // An edit keeps the manifest's own driver and vehicle; a new one needs them to dispatch.
    const tripOk = !!editing || this.dispatchForm.valid;
    if (!tripOk) this.dispatchForm.markAllAsTouched();
    const why = !hub ? 'Pick a hub at the top first.' : !to ? 'Pick where to send it first.'
      : !this.selectedIds().size ? 'Select at least one shipment first.'
      : this.wrongLane().length ? 'Some selected shipments already have a different next stop. Remove them first.'
      : this.addingVehicle() ? 'Save the hired vehicle first, or cancel it.'
      : this.form.invalid ? formProblems(this.form) : !tripOk ? formProblems(this.dispatchForm) : null;
    if (why) { this.notify.error(why); return; }
    if (this.form.invalid || !to || !tripOk || !hub || this.saving() || this.addingVehicle()
      || !this.selectedIds().size || this.wrongLane().length) return;
    const body = { deliveryBranchId: to, shipmentIds: [...this.selectedIds()] };
    if (!editing) { this.createAndDispatch(hub, to, body.shipmentIds); return; }
    this.saving.set(true);
    // Driver and vehicle belong to Manifest Dispatch; an edit keeps what the manifest has.
    this.manifestService.update(editing.id, {
      ...body, driverName: editing.driverName ?? null, driverMobile: editing.driverMobile ?? null,
      vehicleId: editing.vehicleId ?? null, hireCharge: editing.hireCharge ?? null, version: editing.version
    }).subscribe({
      next: (m) => {
        this.saving.set(false);
        this.clearForm();
        this.notify.success(`Manifest ${m.manifestNumber} saved.`);
        this.backToDispatch(m.id);
      },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the manifest.'); }
    });
  }

  /** Create & Dispatch: makes the manifest with its driver and vehicle, asks about E-Way Bills,
   *  then dispatches it. A failed or declined dispatch leaves it Created for Manifest Dispatch. */
  private createAndDispatch(hub: string, to: string, shipmentIds: string[]): void {
    const v = this.dispatchForm.getRawValue();
    const vehicleId = v.vehicleId as string;
    const driverName = String(v.driverName).trim();
    const driverMobile = String(v.driverMobile).trim();
    const hireCharge = this.hiredVehicleIds().has(vehicleId) ? num(v.hireCharge) : null;
    const vehicle = this.vehicleOptions().find((o) => o.value === vehicleId)?.label ?? '—';
    this.saving.set(true);
    this.result.set(null);
    this.manifestService.create({
      deliveryBranchId: to, shipmentIds, bookingBranchId: hub, deliveryMode: 'BRANCH_DELIVERY', destinationCity: null,
      hubTransfer: this.branches().some((b) => b.id === to && b.type === 'HUB'),
      driverName, driverMobile, vehicleId, hireCharge
    }).subscribe({
      next: (m) => {
        askAboutEwayBills(this.manifestService.ewayBillWarnings(m.id), this.dialogs).pipe(
          switchMap((go) => go ? this.movementService.dispatch({
            manifestId: m.id, vehicleId, driverName, driverMobile,
            departureTime: v.departureTime ? new Date(v.departureTime).toISOString() : null,
            fuelCost: num(v.fuelCost), driverAdvance: num(v.driverAdvance),
            tollAmount: num(v.tollAmount), otherAmount: num(v.otherAmount), hireCharge
          }) : of(null))
        ).subscribe({
          next: (r: DispatchManifestResponse | null) => {
            this.saving.set(false);
            this.clearForm();
            if (r) {
              this.result.set({ manifestNumber: r.manifestNumber ?? m.manifestNumber, shipmentCount: r.shipmentCount ?? shipmentIds.length,
                vehicle, driverName: r.driverName ?? driverName });
              this.notify.success(`Manifest ${m.manifestNumber} created and dispatched.`);
            } else {
              this.notify.info(`Manifest ${m.manifestNumber} created but not dispatched. Dispatch it from Manifest Dispatch.`);
            }
            this.reload();
          },
          error: (e: HttpErrorResponse) => {
            this.saving.set(false);
            this.clearForm();
            this.notify.error(`Manifest ${m.manifestNumber} was created but not dispatched: ${e.error?.message ?? 'dispatch failed'}. Dispatch it from Manifest Dispatch.`);
            this.reload();
          }
        });
      },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the manifest.'); }
    });
  }

  /** Opens Manifest Finalization on the dispatched manifest, where its THC prints. */
  printResult(): void {
    const r = this.result();
    if (r) this.router.navigate(['/hub-operations/dispatch'], { queryParams: { manifestNumber: r.manifestNumber } });
  }

  // ── hired vehicle, as on Manifest Dispatch ────────────────────────────────
  cancelAddVehicle(): void {
    this.addingVehicle.set(false);
    this.newVehicleNumber.reset('');
    this.newVehicleCharge.reset(null);
    this.newVehicleNote.reset('');
  }

  saveNewVehicle(): void {
    if (this.savingVehicle()) return;
    const number = (this.newVehicleNumber.value ?? '').toUpperCase().replace(/\s+/g, '');
    this.newVehicleNumber.setValue(number);
    if (this.newVehicleNumber.invalid || this.newVehicleCharge.invalid || this.newVehicleNote.invalid) {
      this.newVehicleNumber.markAsTouched();
      this.newVehicleCharge.markAsTouched();
      this.notify.error(this.newVehicleNumber.invalid ? 'Enter a valid vehicle number.' : this.newVehicleCharge.invalid ? 'The charge is not valid.' : 'The description is too long.');
      return;
    }
    const charge = this.newVehicleCharge.value;
    this.savingVehicle.set(true);
    this.vehicleService.createHired(number, 'OTHER', this.newVehicleNote.value?.trim() || null).subscribe({
      next: (veh) => {
        this.savingVehicle.set(false);
        this.hiredVehicleIds.update((set) => new Set([...set, veh.id]));
        this.vehicleOptions.update((o) => [...o, { value: veh.id, label: `${veh.vehicleNumber} — Hired` }]);
        this.dc('vehicleId').setValue(veh.id);
        this.dc('hireCharge').setValue(charge);
        this.cancelAddVehicle();
        this.notify.success(`Vehicle ${veh.vehicleNumber} added and selected.`);
      },
      error: (e: HttpErrorResponse) => { this.savingVehicle.set(false); this.notify.error(e.error?.message ?? 'Could not add vehicle.'); }
    });
  }

  /** From and to are this hub; the server dispatches it at once. */
  private createPickup(): void {
    const hub = this.hubId();
    if (this.pickupForm.invalid) { this.pickupForm.markAllAsTouched(); this.notify.error(formProblems(this.pickupForm)); return; }
    if (!hub || !this.selectedIds().size) { this.notify.error(hub ? 'Select at least one shipment first.' : 'Pick a hub at the top first.'); return; }
    if (this.pickupForm.invalid || !hub || this.saving() || !this.selectedIds().size) return;
    const v = this.pickupForm.getRawValue();
    const driverName = (v.driverName ?? '').trim();
    const driverMobile = (v.driverMobile ?? '').trim();
    this.saving.set(true);
    this.manifestService.create({
      bookingBranchId: hub, deliveryBranchId: hub, shipmentIds: [...this.selectedIds()],
      deliveryMode: 'BRANCH_DELIVERY', hubTransfer: false, pickupToHub: true,
      ...(v.vehicleId ? { vehicleId: v.vehicleId } : {}),
      ...(driverName ? { driverName } : {}),
      ...(driverMobile ? { driverMobile } : {})
    }).subscribe({
      next: (m) => {
        this.saving.set(false);
        this.clearForm();
        this.notify.success(`Pickup manifest ${m.manifestNumber} created and dispatched. Receive it at Manifest Receive.`);
        this.reload();
      },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the manifest.'); }
    });
  }

  edit(m: Manifest): void {
    this.manifestService.shipments(m.id).subscribe({
      next: (rows) => {
        this.clearForm();
        this.pickup.set(false);
        this.editing.set(m);
        this.c('branchId').setValue(m.deliveryBranchId);
        this.loadStock(rows.filter((s) => s.status === 'MANIFEST_CREATED'));
        this.desk()?.nativeElement.scrollIntoView?.({ behavior: 'smooth', block: 'start' });
      },
      error: (e: HttpErrorResponse) => this.notify.error(e.error?.message ?? 'Could not open the manifest.')
    });
  }

  cancelEdit(): void {
    const id = this.editing()?.id;
    this.clearForm();
    if (id) this.backToDispatch(id); else this.loadStock([]);
  }

  /** An edit always starts from Manifest Dispatch; go back there with the manifest picked. */
  private backToDispatch(id: string): void {
    this.router.navigate(['/hub-operations/manifest-dispatch'], { queryParams: { select: id } });
  }

  private clearForm(): void {
    this.editing.set(null);
    this.form.reset();
    this.pickupForm.reset();
    this.dispatchForm.reset({ departureTime: nowLocalDateTime() });
    this.cancelAddVehicle();
    this.submitTried.set(false);
    this.scanned.set(new Map());
  }
}
