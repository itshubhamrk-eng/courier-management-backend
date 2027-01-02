import { MatDialog } from '@angular/material/dialog';
import { PrintLogService } from '@features/print-log/print-log.service';
import { renderLoadingSheetHtml } from './loading-sheet-print.util';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { catchError, forkJoin, of } from 'rxjs';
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
import { branchLabel, branchPrintName } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';
import { CompanyProfileService, CompanyLetterhead } from '@features/company/company-profile.service';
import { companyAddressLine } from '@features/shipment/consignment-print.util';
import { withReason } from '@shared/utils/error-reason.util';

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
            @if (branchError()) { <p class="empty" role="alert">{{ branchError() }}</p> }
            @else if (myBranchId && !loadingBranches() && !branchOptions().length) {
              <p class="empty">No branch has a BOOKED shipment from your branch right now.</p>
            }
          }
          @if (!myBranchId) { <p class="empty" role="alert">{{ noBranchReason() }}</p> }
          @else if (loadError()) { <p class="empty" role="alert">{{ loadError() }}</p> }
          @else if (c('deliveryBranchId').value) {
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
            <app-button type="submit" icon="add_box" [loading]="creating()">Create Manifest Creation</app-button>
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
  private readonly companyProfile = inject(CompanyProfileService);
  /** Letterhead for the print header, the same one the DRS and Trip Hire Challan use. */
  private readonly companyLetterhead = signal<CompanyLetterhead | null>(null);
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
  /** Same branches without the (CODE), for the printed Loading Sheet only. */
  private readonly printBranchNames = signal<Map<string, string>>(new Map());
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
  protected readonly loadError = signal<string | null>(null);
  /** Why the list of delivery branches is empty, when it could not be read. */
  protected readonly branchError = signal<string | null>(null);
  protected readonly loadingShipments = signal(false);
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
    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((c) => this.companyLetterhead.set(c));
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
      this.printBranchNames.set(new Map(list.map((b) => [b.id, branchPrintName(b)])));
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

  /** Without a branch nothing can be listed or created; says what to do about it. */
  protected noBranchReason(): string {
    return this.acting.canAct()
      ? 'Pick your branch or hub in "Create manifest as branch / hub" at the top. Its shipments show only after that.'
      : 'No branch is assigned to your login. Ask your company admin to assign one.';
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
    this.branchError.set(null);
    this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId,
      status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, flowType: 'STANDARD',
      awaitingPickup: false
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
      error: (err: unknown) => {
        this.branchOptions.set([]); this.loadingBranches.set(false);
        this.branchError.set(withReason('Could not load the branches.', err));
      }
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
    this.loadError.set(null);
    this.createForm.get('shipmentIds')!.setValue([]);
    if (!hubId || !this.myBranchId) { this.loadingShipments.set(false); return; }
    this.loadingShipments.set(true);
    this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, unassignedDeliveryBranch: true,
      status: ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string, flowType: 'STANDARD',
      awaitingPickup: false
    }).subscribe({
      next: (p) => { this.bookedShipments.set(p.content); this.loadingShipments.set(false); },
      error: (err: unknown) => { this.bookedShipments.set([]); this.loadingShipments.set(false); this.loadError.set(withReason('Could not load the shipments.', err)); }
    });
  }

  private loadBooked(deliveryBranchId: string | null): void {
    this.bookedShipments.set([]);
    this.loadError.set(null);
    this.createForm.get('shipmentIds')!.setValue([]);
    if (!deliveryBranchId || !this.myBranchId) { this.loadingShipments.set(false); return; }
    this.loadingShipments.set(true);
    // Same current/next-location matching as loadEligibleDeliveryBranches — the shipment
    // picker for a chosen destination must use the identical criteria that produced it as
    // an option, or a crossing shipment picked as "eligible" here would vanish from the list.
    const status = ['BOOKED', 'READY_FOR_MANIFEST'] as unknown as string;
    const lane$ = this.shipmentService.list({
      page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, nextLocationId: deliveryBranchId,
      status, flowType: 'STANDARD', awaitingPickup: false
    });
    // At a hub, shipments nobody has routed yet are offered for any branch too.
    const source$ = this.atHub()
      ? forkJoin([lane$, this.shipmentService.list({
          page: 0, size: ALL_ROWS, currentLocationId: this.myBranchId, unassignedDeliveryBranch: true,
          status, flowType: 'STANDARD', awaitingPickup: false
        })]).pipe(map(([a, b]) => [...a.content, ...b.content]))
      : lane$.pipe(map((p) => p.content));
    source$.subscribe({
      next: (rows) => { this.bookedShipments.set(rows); this.loadingShipments.set(false); },
      error: (err: unknown) => { this.bookedShipments.set([]); this.loadingShipments.set(false); this.loadError.set(withReason('Could not load the shipments.', err)); }
    });
  }

  createManifest(): void {
    if (!this.myBranchId) { this.notify.error(this.noBranchReason()); return; }
    const v = this.createForm.getRawValue();
    const mode = this.mode();
    if (!v.deliveryBranchId) {
      this.notify.error(mode === 'all' ? 'Pick where to send it first.' : mode === 'hub' ? 'Pick a hub first.' : mode === 'vendor' ? 'Pick a vendor first.' : 'Pick a delivery branch first.');
      return;
    }
    if (!v.shipmentIds?.length) {
      this.notify.error(this.bookedShipments().length ? 'Select at least one shipment from the list.'
        : this.loadingShipments() ? 'Shipments are still loading. Wait a moment.'
        : this.loadError() ?? 'No shipment is waiting to be sent there.');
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

  protected printLoadingSheet(m: Manifest): void {
    this.manifestService.shipments(m.id).subscribe({
      next: (shipments) => this.openLoadingSheetTab(m, shipments),
      error: () => this.openLoadingSheetTab(m, [])
    });
  }

  private openLoadingSheetTab(m: Manifest, shipments: Shipment[]): void {
    const win = window.open('', '_blank');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the manifest creation.'); return; }
    const c = this.companyLetterhead();
    this.printLog.printWindow(win, renderLoadingSheetHtml(m, shipments, {
      topayModeIds: this.topayModeIds(),
      companyName: c?.companyName ?? this.auth.companyName(), companyLogo: c?.logo ?? this.auth.companyLogo(),
      companyAddress: companyAddressLine(c), companyGst: c?.gstNumber ?? null, companyContact: c?.mobile ?? null,
      fromLabel: m.pickupFromName || (this.branchNames().get(m.bookingBranchId) ?? null),
      toLabel: m.deliveryBranchId ? this.printBranchNames().get(m.deliveryBranchId) ?? null : null
    }), 'LOADING_SHEET', m.id, m.manifestNumber,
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
