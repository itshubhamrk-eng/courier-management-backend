import { MatDialog } from '@angular/material/dialog';
import { PrintLogService } from '@features/print-log/print-log.service';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { forkJoin } from 'rxjs';
import { map } from 'rxjs/operators';
import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { ShipmentService } from '@features/shipment/shipment.service';
import { Manifest, Shipment } from '@core/models/shipment.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { ManifestCard } from './components/manifest-card';
import { WarehouseIllustration } from '@shared/components/illustrations/warehouse-illustration';
import { branchLabel } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';

/**
 * Manifest Creation — creating a manifest already is "manifest creation created" (V20, on direct
 * request: "manifest created as outscan created" — one milestone, not two, so there is
 * no separate scan action here any more). The brief's own page asked for "Search
 * Manifest / Display Shipments / Scan Tracking Number / Bulk Scan / Show Scan Count",
 * written when it assumed a manifest module already existed and scanning was its own
 * step; since neither was true (see MEMORY/modules/shipment-movement.md), this page
 * carries the "Create Manifest" form that makes one, then lists every open (not yet
 * dispatched) manifest as its own card — heading is the manifest number, its lane,
 * total weight and total parcel count, with the LR table underneath. See ManifestCard.
 */
@Component({
  selector: 'app-loading-sheet',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiCard, UiLoader, UiButton, UiSelect, UiAutocomplete, ManifestCard, WarehouseIllustration],
  template: `
    <div class="page">
      <header class="page__head" data-tour="loading-sheet-head">
        <div class="page__head-row">
          <app-warehouse-illustration class="page__head-ill" [size]="52" />
          <div><h1 class="text-h1">Manifest Creation</h1>
          <p class="text-caption">Manifests ready to dispatch — creating one already counts as manifest creation created.</p></div>
        </div>
        <app-act-as-branch label="Create manifest as branch / hub" />
        <app-button variant="stroked" icon="refresh" (pressed)="loadOpenManifests()">Refresh</app-button>
      </header>

      <app-card title="Create Manifest Creation" [subtitle]="mode() === 'all' ? 'Pick a hub, branch or vendor, select the shipments, then create the sheet.' : 'Send to a hub or to a branch, select the booked shipments, then create the sheet.'">
        @if (mode() !== 'all') {
        <div class="mode-toggle">
          <app-button [variant]="mode() === 'hub' ? 'primary' : 'stroked'" (pressed)="setMode('hub')">Send to Hub</app-button>
          @if (!isCp() || directTransferAllowed()) {
            <app-button [variant]="mode() === 'branch' ? 'primary' : 'stroked'" (pressed)="setMode('branch')">{{ isCp() ? 'Send to CP' : 'Send to Branch' }}</app-button>
          }
          @if (!isCp()) {
            <app-button [variant]="mode() === 'vendor' ? 'primary' : 'stroked'" (pressed)="setMode('vendor')">Send to Vendor</app-button>
          }
          @if (atHub()) {
            <app-button [variant]="mode() === 'lane' ? 'primary' : 'stroked'" (pressed)="setMode('lane')">By Delivery Branch (crossing hub)</app-button>
          }
        </div>
        }
        <form [formGroup]="createForm" (ngSubmit)="createManifest()" class="df">
          @if (mode() === 'all') {
            <app-autocomplete [control]="c('deliveryBranchId')" label="Send To" [options]="allDestinationOptions()" placeholder="Search hub, branch or vendor…" />
          } @else if (mode() === 'hub') {
            <app-autocomplete [control]="c('deliveryBranchId')" label="Hub" [options]="hubOptions()" placeholder="Search hub…" />
            @if (!hubOptions().length) { <p class="empty">No hub branch exists yet.</p> }
            @else if (!assignedHubId()) { <p class="text-caption">No hub is assigned to your branch — the Pune hub is selected by default; change it here if needed, or assign one under Masters › Assign Hub to Branch.</p> }
            @else if (!assignedHubUsable()) { <p class="text-caption">Your branch's assigned hub is inactive — pick another hub here, or reassign under Masters › Assign Hub to Branch.</p> }
            <p class="text-caption">Pick a hub, then select the shipments to send. They go to the hub first; the hub scans in the Manifest Finalization, then creates a Manifest Creation or DRS from there.</p>
          } @else if (mode() === 'vendor') {
            <app-autocomplete [control]="c('deliveryBranchId')" label="Vendor" [options]="vendorOptions()" placeholder="Search vendor…" />
            @if (!vendorOptions().length) { <p class="empty">No active vendor exists yet.</p> }
            <p class="text-caption">Pick a vendor, then select the shipments at your branch to hand to it. The vendor in-scans the manifest, delivers with a POD photo, and TO-PAY freight is debited from its wallet at in-scan.</p>
          } @else if (mode() === 'branch') {
            <app-autocomplete [control]="cityControl" label="City" [options]="branchCityOptions()" placeholder="Search city…" />
            @if (cityValue()) {
              <app-autocomplete [control]="c('deliveryBranchId')" label="Branch" [options]="cityBranchOptions()" placeholder="Search branch…" />
              @if (!cityBranchOptions().length) { <p class="empty">No branch is connected to this city.</p> }
            }
            <p class="text-caption">Pick a city, then a branch in it, then select the shipments currently at your branch to send to it.</p>
          } @else {
            <app-autocomplete [control]="c('deliveryBranchId')" label="Delivery Branch" [options]="branchOptions()" placeholder="Search branch…" />
            @if (!loadingBranches() && !branchOptions().length) {
              <p class="empty">No branch has a BOOKED shipment from your branch right now.</p>
            }
          }
          @if (c('deliveryBranchId').value) {
            @if (bookedShipments().length) {
              <div>
                <span class="text-caption">Booked shipments on this lane — select the ones to manifest</span>
                <div class="tbl__wrap">
                  <table class="tbl">
                    <thead>
                      <tr><th></th><th>#</th><th>Shipment No.</th><th>Sender → Receiver</th><th>From City → To City</th><th class="tbl--right">Weight</th></tr>
                    </thead>
                    <tbody>
                      @for (s of bookedShipments(); track s.id; let i = $index) {
                        <tr (click)="toggleShipment(s.id)">
                          <td><input type="checkbox" [checked]="isSelected(s.id)" (click)="$event.stopPropagation()" (change)="toggleShipment(s.id)" /></td>
                          <td>{{ i + 1 }}</td>
                          <td>{{ s.shipmentNumber }}</td>
                          <td>{{ s.senderName }} → {{ s.receiverName }}</td>
                          <td>{{ s.fromCity || '—' }} → {{ s.toCity || '—' }}</td>
                          <td class="tbl--right">{{ s.chargeableWeight }} kg</td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              </div>
            } @else {
              <p class="empty">{{ mode() === 'lane' || (mode() === 'all' && !sendsLikeHub(c('deliveryBranchId').value)) ? 'No BOOKED shipments on this lane yet.' : 'No shipment at your branch is waiting to be sent.' }}</p>
            }
          }
          <div class="df__bar">
            <app-button type="submit" icon="add_box" [loading]="creating()" [disabled]="!myBranchId">Create Manifest Creation</app-button>
          </div>
        </form>
      </app-card>

      <div class="ml-head">
        <h2 class="text-h2 section-title">Open Manifest Creation</h2>
        <div class="ml-filters">
          <app-autocomplete [control]="filterBranchControl" [options]="allBranchOptions()" placeholder="All lanes" />
          <app-select [control]="sortControl" [options]="sortOptions" />
        </div>
      </div>

      @if (loadingManifests()) {
        <app-loader [minHeight]="120" caption="Loading…" />
      } @else if (!openManifests().length) {
        <app-card><p class="empty">No open manifests — create one above.</p></app-card>
      } @else {
        @for (m of openManifests(); track m.id) {
          <app-manifest-card [manifest]="m" [branchNames]="branchNames()"
            [showDispatchAction]="true" [showRemoveAction]="true" [showPrintAction]="true" [printCount]="printCounts()[m.id] ?? 0"
            (dispatch)="goToDispatch($event)" (removed)="onShipmentRemoved()" (print)="printLoadingSheet($event)" (printHistory)="openPrintHistory($event)" />
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; }
    .ml-head { display:flex; justify-content:space-between; align-items:flex-end; flex-wrap:wrap; gap:12px; }
    .ml-filters { display:flex; gap:10px; min-width:220px; }
    .ml-filters app-select, .ml-filters app-autocomplete { min-width:170px; }
    .mode-toggle { display:flex; gap:8px; margin-bottom:12px; }
    .df { display:flex; flex-direction:column; gap:16px; }
    .df__bar { display:flex; justify-content:flex-end; gap:10px; }
    .section-title { margin:8px 0 0; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .tbl__wrap { margin-top:8px; overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); max-height:320px; overflow-y:auto; }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; position:sticky; top:0; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tbl tbody tr { cursor:pointer; }
    .tbl tbody tr:hover { background:var(--surface-muted); }
    .tbl--right { text-align:right; }
  `]
})
export class LoadingSheet implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly masterData = inject(MasterDataService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly manifestService = inject(ManifestService);
  private readonly printLog = inject(PrintLogService);
  private readonly dialog = inject(MatDialog);
  protected readonly printCounts = signal<Record<string, number>>({});

  protected readonly acting = inject(ActingBranchService);
  /** Own branch, or — for a branch-less admin — the branch/hub picked in "Create manifest as". */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }

  private firstBranchRun = true;
  private readonly branchSwitch = effect(() => {
    this.acting.effectiveId();
    if (this.firstBranchRun) { this.firstBranchRun = false; return; }
    untracked(() => {
      this.bookedShipments.set([]);
      this.createForm.reset({ deliveryBranchId: null, shipmentIds: [] });
      this.assignedHubId.set(this.branchAssignedHub.get(this.myBranchId ?? '') ?? null);
      this.pickDefaultMode();
      this.loadEligibleDeliveryBranches();
    });
  });
  private branchAssignedHub = new Map<string, string | null>();

  readonly creating = signal(false);
  readonly bookedShipments = signal<Shipment[]>([]);
  readonly branchOptions = signal<SelectOption[]>([]);
  readonly loadingBranches = signal(true);
  readonly branchNames = signal<Map<string, string>>(new Map());
  readonly openManifests = signal<Manifest[]>([]);
  readonly loadingManifests = signal(true);
  /** Ids of payment modes that are `collectAtDelivery` but NOT `cashOnDelivery` — same
   *  "To Pay Freight" definition THC's own print uses; see TripHireChallan.topayModeIds. */
  readonly topayModeIds = signal<Set<string>>(new Set());

  /** 'hub' (default) = pick a hub, then the shipments; 'branch' = pick a branch, then the shipments; 'lane' = the old branch-first flow, still needed for a crossing hub's own
   *  shipments (already carrying a real next-stop branch) or any legacy shipment. */
  /** 'all' = a hub's own screen: no tabs, one Send To list of every hub, branch and vendor. */
  readonly mode = signal<'hub' | 'branch' | 'vendor' | 'lane' | 'all'>('hub');
  protected readonly branchTypes = signal<Map<string, string>>(new Map());
  protected readonly allDestinationOptions = computed<SelectOption[]>(() => {
    const types = this.branchTypes();
    const kind = (id: string) => this.hubIds().has(id) ? 'Hub' : this.vendorIds().has(id) ? 'Vendor'
      : types.get(id) === 'CP' ? 'CP' : 'Branch';
    return this.allBranchOptions().filter((o) => o.value !== this.myBranchId)
      .map((o) => ({ value: o.value, label: `${o.label} · ${kind(o.value)}` }));
  });
  readonly assignedHubId = signal<string | null>(null);
  readonly hubIds = signal<Set<string>>(new Set());
  readonly vendorIds = signal<Set<string>>(new Set());
  readonly cpIds = signal<Set<string>>(new Set());
  /** A Channel Partner only sends to a hub — unless an admin approved direct CP-to-CP transfer. */
  readonly isCp = computed(() => !!this.myBranchId && this.cpIds().has(this.myBranchId));
  readonly directTransferAllowed = signal(false);
  protected readonly vendorOptions = computed<SelectOption[]>(() =>
    this.allBranchOptions().filter((o) => this.vendorIds().has(o.value) && o.value !== this.myBranchId));
  protected readonly hubOptions = computed<SelectOption[]>(() =>
    this.allBranchOptions().filter((o) => this.hubIds().has(o.value) && o.value !== this.myBranchId));

  protected readonly allBranchOptions = computed<SelectOption[]>(() =>
    [...this.branchNames().entries()]
      .map(([id, label]) => ({ value: id, label }))
      .sort((a, b) => a.label.localeCompare(b.label)));

  /** Every branch but this one — Manifest Creation's "assign a delivery branch" picker, once a
   *  destination city is chosen. Unlike `branchOptions`, not derived from any shipment's
   *  own data: nothing has decided a branch for these shipments yet, so any branch is a
   *  valid destination. */
  protected readonly assignableBranchOptions = computed<SelectOption[]>(() =>
    this.allBranchOptions().filter((o) => o.value !== this.myBranchId
      // Only CP / Hub destinations are offered (BRANCH offices and vendors are not).
      && (this.cpIds().has(o.value) || (!this.isCp() && this.hubIds().has(o.value)))));

  /** Send-to-Branch mode: city filter first, then only that city's branches. */
  readonly cityControl = new FormControl<string | null>(null);
  protected readonly cityValue = signal<string | null>(null);
  protected readonly branchCities = signal<Map<string, string>>(new Map());
  protected readonly branchCityOptions = computed<SelectOption[]>(() =>
    [...new Set(this.assignableBranchOptions().map((o) => this.branchCities().get(o.value)).filter((c): c is string => !!c))]
      .sort((a, b) => a.localeCompare(b)).map((c) => ({ value: c, label: c })));
  protected readonly cityBranchOptions = computed<SelectOption[]>(() => {
    const city = this.cityValue();
    return city ? this.assignableBranchOptions().filter((o) => this.branchCities().get(o.value) === city) : [];
  });

  readonly sortOptions: SelectOption[] = [
    { value: 'createdAt,desc', label: 'Newest First' },
    { value: 'createdAt,asc', label: 'Oldest First' },
    { value: 'manifestNumber,asc', label: 'Manifest No. (A–Z)' },
    { value: 'manifestNumber,desc', label: 'Manifest No. (Z–A)' }
  ];
  readonly filterBranchControl = new FormControl<string | null>(null);
  readonly sortControl = new FormControl<string>('createdAt,desc');

  readonly createForm: FormGroup = this.fb.group({
    deliveryBranchId: [null as string | null],
    shipmentIds: [[] as string[], Validators.required]
  });

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Operations' }, { label: 'Manifest Creation' }]);
    // Listeners first: the branch directory is cached, so its callback can fire synchronously and
    // preselect the assigned hub — a listener registered after that would miss the change and the
    // shipment list would never load.
    this.createForm.get('deliveryBranchId')!.valueChanges.subscribe((id) => {
      if (this.mode() === 'lane' || (this.mode() === 'all' && id && !this.sendsLikeHub(id))) this.loadBooked(id);
      else this.loadBookedForHub(id);
    });
    this.cityControl.valueChanges.subscribe((city) => {
      this.cityValue.set(city);
      this.createForm.reset({ deliveryBranchId: null, shipmentIds: [] });
      this.bookedShipments.set([]);
    });
    this.masterData.branchDirectory().subscribe((list) => {
      this.branchCities.set(new Map(list.filter((b) => !!b.city).map((b) => [b.id, b.city!.trim()])));
      this.hubIds.set(new Set(list.filter((b) => b.branchType === 'HUB').map((b) => b.id)));
      this.vendorIds.set(new Set(list.filter((b) => b.branchType === 'PICKUP_DELIVERY_PARTNER').map((b) => b.id)));
      this.cpIds.set(new Set(list.filter((b) => b.branchType === 'CP').map((b) => b.id)));
      this.branchTypes.set(new Map(list.map((b) => [b.id, b.branchType ?? ''])));
      this.directTransferAllowed.set(!!list.find((b) => b.id === this.myBranchId)?.directTransferAllowed);
      this.branchAssignedHub = new Map(list.map((b) => [b.id, b.assignedHubId ?? null]));
      this.assignedHubId.set(list.find((b) => b.id === this.myBranchId)?.assignedHubId ?? null);
      this.branchNames.set(new Map(list.map((b) =>
        [b.id, `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}`])));
      this.pickDefaultMode();
      this.loadEligibleDeliveryBranches();
    });
    this.filterBranchControl.valueChanges.subscribe(() => this.loadOpenManifests());
    this.sortControl.valueChanges.subscribe(() => this.loadOpenManifests());
    this.masterData.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: ALL_ROWS, status: 'ACTIVE' }).subscribe((p) =>
      this.topayModeIds.set(new Set(p.content
        .filter((r) => r['collectAtDelivery'] === true && r['cashOnDelivery'] !== true)
        .map((r) => r.id))));
    this.loadOpenManifests();
  }

  goToDispatch(m: Manifest): void {
    this.router.navigate(['/movement/trip-hire-challan'], { queryParams: { manifestNumber: m.manifestNumber } });
  }

  onShipmentRemoved(): void {
    this.loadOpenManifests();
    this.loadEligibleDeliveryBranches();
  }

  /** A hub picks its destination from one list (hubs, branches, vendors), with no tabs;
   *  any other branch keeps the tabs, starting on Send to Hub. */
  private pickDefaultMode(): void {
    if (this.atHub()) { if (this.mode() !== 'all') this.setMode('all'); }
    else if (this.mode() === 'all') this.setMode('hub');
    else this.applyAssignedHub();
  }

  /** A hub or vendor destination takes this hub's unrouted shipments (as the old Hub /
   *  Vendor tabs did); a branch also gets the ones already routed to it (old lane tab). */
  protected sendsLikeHub(id: string | null): boolean {
    return !!id && (this.hubIds().has(id) || this.vendorIds().has(id));
  }

  protected setMode(mode: 'hub' | 'branch' | 'vendor' | 'lane' | 'all'): void {
    this.mode.set(mode);
    this.cityControl.reset(null, { emitEvent: false });
    this.cityValue.set(null);
    this.createForm.reset({ deliveryBranchId: null, shipmentIds: [] });
    this.bookedShipments.set([]);
    this.applyAssignedHub();
  }

  /** Every branch can send to a hub or to a branch; only a hub also gets the crossing-lane mode. */
  protected atHub(): boolean { return !!this.myBranchId && this.hubIds().has(this.myBranchId); }

  protected assignedHubUsable(): boolean {
    const hubId = this.assignedHubId();
    return !!hubId && this.hubOptions().some((o) => o.value === hubId);
  }

  /** Hub mode is the default: preselects this branch's assigned hub (if it has one and it is
   *  still a pickable hub). */
  private applyAssignedHub(): void {
    if (this.mode() !== 'hub' || this.c('deliveryBranchId').value) return;
    const hubs = this.hubOptions();
    const assigned = this.assignedHubId();
    // Assigned hub first; otherwise the Pune hub (the company's main hub), or the only hub there is.
    const pick = hubs.find((o) => o.value === assigned)
      ?? hubs.find((o) => /pune/i.test(o.label))
      ?? (hubs.length === 1 ? hubs[0] : undefined);
    if (pick) this.createForm.get('deliveryBranchId')!.setValue(pick.value);
  }

  protected c(name: string): FormControl { return this.createForm.get(name) as FormControl; }

  protected isSelected(shipmentId: string): boolean {
    return (this.c('shipmentIds').value as string[]).includes(shipmentId);
  }

  protected toggleShipment(shipmentId: string): void {
    const control = this.c('shipmentIds');
    const current = control.value as string[];
    control.setValue(
      current.includes(shipmentId) ? current.filter((id) => id !== shipmentId) : [...current, shipmentId]);
  }

  /**
   * Delivery Branch lists branches this branch actually has a shipment ready to hand off
   * to right now — never the signed-in user's own (current) branch, and never a branch
   * whose eligible shipments have already all been manifested. Matched on `currentLocationId`
   * (where a shipment physically is, not necessarily where it was booked — a shipment past
   * its first crossing hop sits at a hub, not its booking branch) and `status` BOOKED or
   * READY_FOR_MANIFEST (the crossing-hub equivalent of BOOKED, see
   * `ShipmentStatus.READY_FOR_MANIFEST`). Options are the shipments' own `nextLocationId`
   * (their immediate next stop — a further crossing hub, or the real delivery branch once
   * every hop is done), falling back to `deliveryBranchId` for a pre-crossing shipment with
   * no `nextLocationId` written. Derived from the shipments themselves, not the full branch
   * directory — a branch with nothing eligible simply doesn't appear.
   */
  private loadEligibleDeliveryBranches(): void {
    if (!this.myBranchId) { this.loadingBranches.set(false); return; }
    this.loadingBranches.set(true);
    this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId,
      status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, flowType: 'STANDARD'
    }).subscribe({
      next: (p) => {
        const names = this.branchNames();
        const eligible = new Set(
          p.content.map((s) => s.nextLocationId ?? s.deliveryBranchId)
            .filter((id): id is string => !!id && id !== this.myBranchId));
        // A hub's received shipments have no next stop yet — the operator picks the branch here
        // (or makes a DRS instead), so any branch is a valid destination while such stock exists.
        if (this.atHub() && p.content.some((s) => !s.nextLocationId && !s.deliveryBranchId)) {
          [...names.keys()].filter((id) => id !== this.myBranchId && !this.hubIds().has(id))
            .forEach((id) => eligible.add(id));
        }
        const options = [...eligible]
          .map((id) => ({ value: id, label: names.get(id) ?? id }))
          .sort((a, b) => a.label.localeCompare(b.label));
        this.branchOptions.set(options);
        this.loadingBranches.set(false);
      },
      error: () => { this.branchOptions.set([]); this.loadingBranches.set(false); }
    });
  }

  loadOpenManifests(): void {
    this.loadingManifests.set(true);
    this.manifestService.list({
      page: 0, size: ALL_ROWS, status: 'CREATED', sort: this.sortControl.value || 'createdAt,desc',
      deliveryBranchId: this.filterBranchControl.value ?? undefined,
      flowType: 'STANDARD'
    }).subscribe({
      next: (p) => { this.openManifests.set(p.content); this.loadingManifests.set(false); this.refreshPrintCounts(); },
      error: () => { this.openManifests.set([]); this.loadingManifests.set(false); }
    });
  }

  /** Hub mode's shipment picker — every shipment at this branch that no one has routed yet
   *  (no next stop, no delivery branch), whatever its destination: the hub sorts them onward. */
  private loadBookedForHub(hubId: string | null): void {
    this.bookedShipments.set([]);
    this.createForm.get('shipmentIds')!.setValue([]);
    if (!hubId || !this.myBranchId) return;
    this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, unassignedDeliveryBranch: true,
      status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, flowType: 'STANDARD'
    }).subscribe({
      next: (p) => this.bookedShipments.set(p.content),
      error: () => this.bookedShipments.set([])
    });
  }

  private loadBooked(deliveryBranchId: string | null): void {
    this.bookedShipments.set([]);
    this.createForm.get('shipmentIds')!.setValue([]);
    if (!deliveryBranchId || !this.myBranchId) return;
    // Same current/next-location matching as loadEligibleDeliveryBranches — the shipment
    // picker for a chosen destination must use the identical criteria that produced it as
    // an option, or a crossing shipment picked as "eligible" here would vanish from the list.
    const status = ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string;
    const lane$ = this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, nextLocationId: deliveryBranchId,
      status, flowType: 'STANDARD'
    });
    // At a hub, shipments nobody has routed yet are offered for any branch too.
    const source$ = this.atHub()
      ? forkJoin([lane$, this.shipmentService.list({
          page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, unassignedDeliveryBranch: true,
          status, flowType: 'STANDARD'
        })]).pipe(map(([a, b]) => [...a.content, ...b.content]))
      : lane$.pipe(map((p) => p.content));
    source$.subscribe({
      next: (rows) => this.bookedShipments.set(rows),
      error: () => this.bookedShipments.set([])
    });
  }

  createManifest(): void {
    if (this.createForm.invalid || !this.myBranchId) { this.createForm.markAllAsTouched(); return; }
    const v = this.createForm.getRawValue();
    const mode = this.mode();
    if (!v.deliveryBranchId) {
      this.notify.error(mode === 'all' ? 'Pick where to send it first.' : mode === 'hub' ? 'Pick a hub first.' : mode === 'vendor' ? 'Pick a vendor first.' : 'Pick a delivery branch first.');
      return;
    }
    this.creating.set(true);
    this.manifestService.create({
      bookingBranchId: this.myBranchId,
      deliveryBranchId: v.deliveryBranchId,
      deliveryMode: 'BRANCH_DELIVERY',
      destinationCity: null,
      shipmentIds: v.shipmentIds,
      hubTransfer: mode === 'hub' || (mode === 'all' && this.hubIds().has(v.deliveryBranchId))
    }).subscribe({
      next: (m) => {
        this.creating.set(false);
        this.notify.success(`Manifest ${m.manifestNumber} created.`);
        this.setMode(mode);
        this.loadOpenManifests();
        this.loadEligibleDeliveryBranches();
      },
      error: (e: HttpErrorResponse) => { this.creating.set(false); this.notify.error(e.error?.message ?? 'Could not create the manifest.'); }
    });
  }

  private esc(s: string | null | undefined): string {
    return (s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  /** Same branded challan layout as `TripHireChallan.renderThcHtml`, retitled and with the
   *  VEHICLE NO / DRIVER NAME meta cells swapped for FROM / TO BRANCH — a Manifest Creation
   *  manifest is still CREATED, so no vehicle or driver exists yet to print. */
  private renderLoadingSheetHtml(m: Manifest, shipments: Shipment[]): string {
    const topayIds = this.topayModeIds();
    const topayFreight = (s: Shipment): number | null => topayIds.has(s.paymentModeId) ? (s.netAmount ?? 0) : null;
    const totalWeight = shipments.reduce((sum, s) => sum + (s.chargeableWeight ?? 0), 0);
    const totalFreight = shipments.reduce((sum, s) => sum + (topayFreight(s) ?? 0), 0);
    const bookingDate = (s: Shipment) => s.bookingDate ? this.esc(new Date(s.bookingDate).toLocaleDateString('en-GB')) : '—';
    const rows = shipments.map((s, i) => `<tr>
      <td class="center">${i + 1}</td>
      <td>${this.esc(s.shipmentNumber)}</td>
      <td>${this.esc(s.senderName)}</td>
      <td>${this.esc(s.receiverName)}</td>
      <td>${this.esc(s.fromCity) || '—'}</td>
      <td>${this.esc(s.toCity) || '—'}</td>
      <td class="center">${bookingDate(s)}</td>
      <td class="right">${s.chargeableWeight}</td>
      <td class="right">${topayFreight(s) ?? ''}</td>
    </tr>`).join('');
    const created = m.createdAt ? new Date(m.createdAt) : null;
    const companyName = this.esc(this.auth.companyName() ?? 'Manifest Creation');
    const companyLogo = this.auth.companyLogo();
    const fromLabel = this.esc(this.branchNames().get(m.bookingBranchId) ?? '—');
    const toLabel = m.deliveryMode === 'DIRECT_COMPANY_DELIVERY'
      ? 'Direct Company Delivery'
      : this.esc((m.deliveryBranchId ? this.branchNames().get(m.deliveryBranchId) : null) ?? '—');

    return `<!doctype html><html><head><meta charset="utf-8"><title>Manifest Creation ${this.esc(m.manifestNumber)}</title>
      <style>
        * { box-sizing: border-box; }
        body { margin: 0; padding: 20px; background: #f3f3f3; font-family: Arial, Helvetica, sans-serif; color: #111; font-size: 12px; }
        .toolbar { width: 900px; margin: 0 auto 10px; }
        button { padding: 5px 12px; margin-right: 5px; border: 1px solid #777; background: #eee; cursor: pointer; font-size: 15px; }
        .challan { width: 900px; margin: auto; background: #fff; border: 1px solid #777; }
        .title { text-align: center; font-size: 18px; font-weight: bold; padding: 4px 0; border-bottom: 1px solid #777; }
        .header { display: grid; grid-template-columns: 1fr 230px; border-bottom: 1px solid #777; }
        .company-info { text-align: center; padding: 10px; line-height: 15px; }
        .company-info .big { font-size: 16px; font-weight: bold; }
        .company-info .mark { max-width: 100%; max-height: 40px; object-fit: contain; }
        .challan-box { border-left: 1px solid #777; padding: 10px; text-align: center; }
        .challan-number { font-size: 15px; font-weight: bold; }
        .meta { display: grid; grid-template-columns: repeat(4, 1fr); border-bottom: 1px solid #777; }
        .meta div { padding: 4px 6px; border-right: 1px solid #777; }
        .meta div:last-child { border-right: 0; }
        .label { font-weight: bold; display: block; }
        table { width: 100%; border-collapse: collapse; table-layout: fixed; }
        th, td { border-right: 1px solid #777; border-bottom: 1px solid #777; padding: 3px 4px; vertical-align: middle; height: 19px; word-wrap: break-word; }
        th { font-weight: bold; text-align: center; background: #fafafa; font-size: 11px; }
        td { font-size: 11px; }
        td.center, th.center { text-align: center; }
        td.right, th.right { text-align: right; }
        .c-sr { width: 30px; }
        .c-date { width: 75px; }
        .c-weight, .c-freight { width: 75px; }
        .total-row td { font-weight: bold; height: 22px; }
        .footer { display: grid; grid-template-columns: 1fr 150px; min-height: 38px; }
        .footer-left { padding: 5px; border-right: 1px solid #777; }
        .footer-right { text-align: center; padding: 5px; font-weight: bold; }
        .signature { height: 22px; margin-top: 2px; }
        @media print {
          body { background: #fff; padding: 0; margin: 0; }
          .toolbar { display: none; }
          .challan { width: 100%; border: 1px solid #000; }
          @page { size: A4 portrait; margin: 8mm; }
        }
        @media screen and (max-width: 950px) { .challan, .toolbar { width: 100%; overflow-x: auto; } }
      </style></head><body>

      <div class="toolbar">
        <button onclick="window.print()">Print</button>
        <button onclick="window.print()">Download PDF</button>
      </div>

      <div class="challan">
        <div class="title">LOADING SHEET</div>

        <div class="header">
          <div class="company-info">${companyLogo ? `<img class="mark" src="${this.esc(companyLogo)}" alt="${companyName}">` : `<span class="big">${companyName}</span>`}</div>
          <div class="challan-box">
            <div class="challan-number">${this.esc(m.manifestNumber)}</div>
          </div>
        </div>

        <div class="meta">
          <div><span class="label">DATE</span>${created ? this.esc(created.toLocaleDateString('en-GB')) : '—'}</div>
          <div><span class="label">TIME</span>${created ? this.esc(created.toLocaleTimeString()) : '—'}</div>
          <div><span class="label">FROM BRANCH</span>${fromLabel}</div>
          <div><span class="label">TO BRANCH</span>${toLabel}</div>
        </div>

        <table>
          <thead><tr>
            <th class="c-sr">SR<br>NO.</th>
            <th>SHIPMENT NO</th>
            <th>CONSIGNOR NAME</th>
            <th>CONSIGNEE NAME</th>
            <th>FROM CITY</th>
            <th>TO CITY</th>
            <th class="c-date">BOOKING<br>DATE</th>
            <th class="c-weight">WEIGHT</th>
            <th class="c-freight">TO PAY<br>FREIGHT</th>
          </tr></thead>
          <tbody>${rows || '<tr><td colspan="9" class="center">No shipments</td></tr>'}</tbody>
          <tfoot><tr class="total-row">
            <td colspan="7" class="right">Total</td>
            <td class="right">${totalWeight}</td>
            <td class="right">${totalFreight}</td>
          </tr></tfoot>
        </table>

        <div class="footer">
          <div class="footer-left"><strong>${companyName}</strong></div>
          <div class="footer-right">SIGNATURE<div class="signature"></div></div>
        </div>
      </div>
    </body></html>`;
  }

  protected printLoadingSheet(m: Manifest): void {
    this.manifestService.shipments(m.id).subscribe({
      next: (shipments) => this.openLoadingSheetTab(m, shipments),
      error: () => this.openLoadingSheetTab(m, [])
    });
  }

  private openLoadingSheetTab(m: Manifest, shipments: Shipment[]): void {
    const win = window.open('', '_blank');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the manifest creation.'); return; }
    this.printLog.printWindow(win, this.renderLoadingSheetHtml(m, shipments), 'LOADING_SHEET', m.id, m.manifestNumber,
      (count) => this.printCounts.update((c) => ({ ...c, [m.id]: count })));
  }

  private refreshPrintCounts(): void {
    const ids = this.openManifests().map((m) => m.id);
    if (!ids.length) return;
    this.printLog.counts('LOADING_SHEET', ids).subscribe({ next: (c) => this.printCounts.set(c), error: () => undefined });
  }

  protected openPrintHistory(m: Manifest): void {
    this.dialog.open<PrintHistoryDialog, PrintHistoryData>(PrintHistoryDialog, {
      data: { docType: 'LOADING_SHEET', docRef: m.id, title: m.manifestNumber }
    });
  }
}
