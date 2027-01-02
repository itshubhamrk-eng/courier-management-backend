import { transportTermsEnglish } from './print-terms.util';
import { A4_PORTRAIT_SAFE_PRINT_CSS } from '../../shared/utils/a4-print-page';
import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, effect, inject, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { PrintLogService } from '@features/print-log/print-log.service';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { Observable, defer, forkJoin, of } from 'rxjs';
import { catchError, filter, map, switchMap } from 'rxjs/operators';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { CompanyProfileService, CompanyLetterhead } from '@features/company/company-profile.service';
import { companyAddressLine, renderPrintHeader, PRINT_HEADER_CSS } from '@features/shipment/consignment-print.util';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { FlowType, Manifest, DispatchManifestResponse, Shipment, VehicleType } from '@core/models/shipment.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { askAboutEwayBills } from '@shared/utils/eway-bill-warning.util';
import { VehicleService } from '@features/manifest/vehicle.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { ShipmentMovementService } from './shipment-movement.service';
import { ManifestCard } from './components/manifest-card';
import { TruckIllustration } from '@shared/components/illustrations/truck-illustration';
import { SettingsService } from '@features/settings/settings.service';
import { branchLabel, branchPrintName } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';
import { formProblems } from '@shared/utils/error-reason.util';

/** Manifest Finalization — renamed from "Dispatch" on direct request; the dispatch
 *  action itself is unchanged. A worklist of every open ("manifest creation created")
 *  manifest, each carrying its own Manifest Finalization action; picking one opens its shipment checklist
 *  and Assign Vehicle & Driver below. Unchecking a shipment only drops its row
 *  client-side (`pendingRemovals` — no popup, no immediate status change, on direct
 *  request); the actual `ManifestService.removeShipment` calls (same mutation
 *  `ManifestCard`'s own remove button uses) fire from `dispatch()`, right before the
 *  dispatch POST itself, so nothing about the manifest changes until Dispatch is
 *  clicked. Requires the manifest to still carry at least one MANIFEST_CREATED
 *  ("manifest creation created") shipment at dispatch time (enforced server-side).
 *  Departure Time is operator-entered and optional — blank defaults server-side to the
 *  dispatch moment itself (see Manifest.dispatch). Once dispatched, the Manifest Finalization preview tab
 *  opens automatically (`window.open` + `document.write`, no PDF service) with the
 *  manifest's vehicle/driver/departure and its LR table; that tab carries its own Print
 *  and Download PDF buttons (both `window.print()` — "Save as PDF" in the browser's print
 *  dialog *is* the PDF export, there's no separate file written). "Preview THC" on this
 *  page just reopens the same tab for an already-dispatched manifest. The Manifest Finalization follows a
 *  branded challan layout (KTC-style: title bar, company/challan-number header, meta strip,
 *  bordered shipment table, total row, terms & conditions, signature footer). The printed
 *  challan number is not `manifestNumber` itself but `Manifest Finalization/<booking-branch-code>/<DDMMYY
 *  dispatch date>/<manifestNumber's own random suffix>` (see `thcNumber()`) — the branch
 *  code and date make it human-readable on paper, the suffix keeps it unique without a new
 *  backend sequence. Its TO PAY FREIGHT column only shows a figure for `topayModeIds` —
 *  `collectAtDelivery` but not `cashOnDelivery` — since COD cash and billed/paid freight
 *  aren't the trip's to-pay amount; the footer total only adds up that column. The print has no INVOICE NO or
 *  E-WAY BILL NO columns (removed on request, 2027-01-01). The header shows the challan number as a barcode
 *  only, no QR code (on request, 2027-01-02). */
@Component({
  selector: 'app-trip-hire-challan',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiCard, UiLoader, UiButton, UiSelect, UiInput, ManifestCard, TruckIllustration],
  template: `
    <div class="page">
      <header class="page__head" data-tour="thc-head">
        <div class="page__head-row">
          <app-truck-illustration class="page__head-ill" [size]="52" />
          <div><h1 class="text-h1">{{ isMsrtc ? 'Finalize Manifest' : 'Manifest Finalization' }}</h1>
          <p class="text-caption">Assign a vehicle and driver, then send the manifest out.</p></div>
        </div>
        <app-act-as-branch label="Finalize as branch / hub" />
        <app-button variant="stroked" icon="refresh" (pressed)="loadOpenManifests()">Refresh</app-button>
      </header>

      @if (!manifest()) {
        <app-card title="Search Manifest">
          <div class="row">
            <app-input [control]="searchControl" label="Manifest Number" placeholder="MFT-260101-1234" (keydown.enter)="search()" />
            <app-button icon="search" [loading]="searching()" (pressed)="search()">Search</app-button>
          </div>
        </app-card>

        <h2 class="text-h2 section-title">{{ isMsrtc ? 'Manifest Created' : 'Manifest Creation Created' }}</h2>
        @if (loadingManifests()) {
          <app-loader [minHeight]="120" caption="Loading…" />
        } @else if (!openManifests().length) {
          <app-card><p class="empty">No manifest is ready for a Manifest Finalization.</p></app-card>
        } @else {
          @for (m of openManifests(); track m.id) {
            <app-manifest-card [manifest]="m" [branchNames]="branchNames()" [showDispatchAction]="true" (dispatch)="selectManifest($event)" />
          }
        }
      }

      @if (manifest(); as m) {
        <app-card>
          <div class="mh">
            <div><strong>{{ m.manifestNumber }}</strong>
              <span class="text-caption">{{ m.pickupFromName || branchNames().get(m.bookingBranchId) || '—' }} → {{ manifestToLabel(m) }} &nbsp;·&nbsp; Status: {{ m.status }}</span></div>
            <div class="mh__actions">
              @if (canCancelDispatched()) {
                <app-button variant="danger" icon="undo" [loading]="cancellingDispatched()" (pressed)="cancelDispatched()">Cancel Manifest</app-button>
              }
              @if (m.status !== 'CREATED' && m.status !== 'CANCELLED') {
                <app-button variant="stroked" icon="print" [loading]="previewing()" (pressed)="previewThc()">{{ thcPrintCount() ? 'Reprint Manifest Finalization (' + thcPrintCount() + ')' : 'Preview THC' }}</app-button>
                @if (thcPrintCount()) {
                  <app-button variant="stroked" icon="history" (pressed)="thcPrintHistory()">Print History</app-button>
                }
              }
              <app-button variant="stroked" icon="close" (pressed)="reset()">Change Manifest</app-button>
            </div>
          </div>
        </app-card>

        @if (m.status === 'CREATED') {
          <app-card title="Shipments on this THC" subtitle="Uncheck a shipment to leave it off this Manifest Finalization — it's removed from the manifest creation when you click Dispatch.">
            @if (loadingShipments()) {
              <app-loader [minHeight]="80" caption="Loading…" />
            } @else if (!manifestShipments().length) {
              <p class="empty">No shipments left on this manifest.</p>
            } @else {
              <div class="tbl__wrap">
                <table class="tbl">
                  <thead>
                    <tr><th></th><th>#</th><th>Shipment No.</th><th>Sender → Receiver</th><th>From Branch → To Branch</th><th>From City → To City</th><th class="tbl--right">Weight</th></tr>
                  </thead>
                  <tbody>
                    @for (s of manifestShipments(); track s.id; let i = $index) {
                      <tr>
                        <td><input type="checkbox" checked (change)="unselectShipment(s)" /></td>
                        <td>{{ i + 1 }}</td>
                        <td>{{ s.shipmentNumber }}</td>
                        <td>{{ s.senderName }} → {{ s.receiverName }}</td>
                        <td>{{ branchNames().get(s.bookingBranchId) || '—' }} → {{ branchNames().get(s.deliveryBranchId ?? '') || '—' }}</td>
                        <td>{{ s.fromCity || '—' }} → {{ s.toCity || '—' }}</td>
                        <td class="tbl--right">{{ s.chargeableWeight }} kg</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </app-card>

          <app-card title="Assign Vehicle & Driver">
            <form [formGroup]="form" (ngSubmit)="dispatch()" class="df">
              <div class="grid2">
                <app-select [control]="c('vehicleId')" label="Vehicle" [options]="vehicleOptions()" placeholder="Select vehicle" />
                <app-input [control]="c('driverName')" label="Driver Name" placeholder="Enter driver name" [maxLength]="120" />
                <app-input [control]="c('driverMobile')" type="tel" [mobile]="true" label="Driver Contact Number" placeholder="e.g. 9876543210" />
              </div>

              <label class="fld"><span class="fld__l">Departure Time</span>
                <input class="fld__i" type="datetime-local" [formControl]="c('departureTime')" />
                <span class="fld__hint">Defaults to now — adjust if the vehicle left earlier/later</span></label>
              <div class="grid2">
                <app-input [control]="c('fuelCost')" type="number" label="Fuel Cost" placeholder="0.00" />
                <app-input [control]="c('driverAdvance')" type="number" label="Driver Advance" placeholder="0.00" />
                <app-input [control]="c('tollAmount')" type="number" label="Toll" placeholder="0.00" />
                <app-input [control]="c('otherAmount')" type="number" label="Other Amount" placeholder="0.00" />
                @if (isHiredSelected()) {
                  <app-input [control]="c('hireCharge')" type="number" label="Vehicle Hire Charge" placeholder="0.00" />
                }
              </div>
              <div class="newveh">
                @if (!addingVehicle()) {
                  <app-button variant="stroked" icon="add" (pressed)="addingVehicle.set(true)">Vehicle not found? Add vehicle</app-button>
                } @else {
                  <div class="grid2">
                    <app-input [control]="newVehicleNumber" label="New Vehicle No." placeholder="e.g. MH12AB1234" [maxLength]="30" />
                    <app-select [control]="newVehicleType" label="Vehicle Type" [options]="vehicleTypeOptions" />
                  </div>
                  <div class="df__bar">
                    <app-button variant="stroked" icon="close" (pressed)="cancelAddVehicle()">Cancel</app-button>
                    <app-button icon="check" [loading]="savingVehicle()" (pressed)="saveNewVehicle()">Save &amp; select vehicle</app-button>
                  </div>
                  <span class="fld__hint">Enter the vehicle number, then fill the fuel / advance / toll / other charges below as usual.</span>
                }
              </div>
              @if (!vehicleOptions().length && !addingVehicle()) { <p class="empty">No active vehicles — use "Add vehicle" above.</p> }
              @if (!manifestShipments().length && !loadingShipments()) { <p class="empty">No shipments left on this manifest — cannot dispatch.</p> }
              <div class="df__bar">
                <app-button type="submit" icon="outbound" [loading]="dispatching()" [disabled]="!manifestShipments().length">Dispatch</app-button>
              </div>
            </form>
          </app-card>
        } @else {
          <app-card title="Shipments on this THC" [subtitle]="m.status === 'CANCELLED' ? 'This manifest was cancelled.' : 'Tracking — this manifest has already been dispatched.'">
            @if (loadingShipments()) {
              <app-loader [minHeight]="80" caption="Loading…" />
            } @else if (!manifestShipments().length) {
              <p class="empty">No shipments on this manifest.</p>
            } @else {
              <div class="tbl__wrap">
                <table class="tbl">
                  <thead>
                    <tr><th>#</th><th>Shipment No.</th><th>Sender → Receiver</th><th>From City → To City</th><th>Status</th>
                      @if (canOverrideStatus()) { <th></th> }</tr>
                  </thead>
                  <tbody>
                    @for (s of manifestShipments(); track s.id; let i = $index) {
                      <tr>
                        <td>{{ i + 1 }}</td>
                        <td>{{ s.shipmentNumber }}</td>
                        <td>{{ s.senderName }} → {{ s.receiverName }}</td>
                        <td>{{ s.fromCity || '—' }} → {{ s.toCity || '—' }}</td>
                        <td>{{ s.status }}</td>
                        @if (canOverrideStatus()) {
                          <td><app-button variant="stroked" icon="edit" (pressed)="openOverride(s)">Change Status</app-button></td>
                        }
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </app-card>

          @if (overridingShipment(); as os) {
            <app-card title="Change status — {{ os.shipmentNumber }}" subtitle="Manual override — bypasses the normal Manifest Finalization/DRS/Deliver flow.">
              <form [formGroup]="overrideForm" (ngSubmit)="submitOverride()" class="df">
                <div class="grid2">
                  <app-select [control]="oc('targetStatus')" label="New Status" [options]="statusOptions" placeholder="Select status" />
                  @if (oc('targetStatus').value === 'OUT_FOR_DELIVERY') {
                    <app-select [control]="oc('deliveryUserId')" label="Delivery User" [options]="driverOptions()" placeholder="Select delivery user" />
                  }
                  @if (oc('targetStatus').value === 'DELIVERED') {
                    <app-input [control]="oc('receiverName')" label="Receiver Name" placeholder="Who received it" />
                  }
                </div>
                <label class="fld"><span class="fld__l">Reason</span>
                  <textarea class="fld__i fld__i--area" rows="2" [formControl]="oc('reason')" placeholder="Why this override is needed"></textarea>
                </label>
                <div class="df__bar">
                  <app-button type="button" variant="stroked" icon="close" (pressed)="overridingShipment.set(null)">Cancel</app-button>
                  <app-button type="submit" icon="check" [loading]="overrideSaving()">Update Status</app-button>
                </div>
              </form>
            </app-card>
          }
        }

        @if (result(); as r) {
          <app-card title="Dispatched">
            <p>{{ r.shipmentCount }} shipment(s) moved to DISPATCHED on vehicle assignment.</p>
          </app-card>
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; }
    .row { display:flex; gap:12px; align-items:flex-end; }
    .row app-input { flex:1; }
    .df { display:flex; flex-direction:column; gap:16px; }
    .df__bar { display:flex; justify-content:flex-end; gap:10px; }
    .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:16px 20px; }
    .otp { display:flex; flex-wrap:wrap; align-items:flex-end; gap:12px; padding:12px; background:var(--surface-muted); border-radius:var(--r-field); }
    .otp app-input { min-width:160px; }
    .otp__ok { font:600 17px var(--font-sans); color:var(--success-600, #1a7f37); }
    .mh { display:flex; justify-content:space-between; align-items:center; gap:12px; }
    .mh strong { display:block; font:600 18px var(--font-sans); }
    .mh__actions { display:flex; gap:10px; }
    .section-title { margin:8px 0 0; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .tbl__wrap { overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tbl--right { text-align:right; }
    .fld { display:flex; flex-direction:column; gap:6px; }
    .fld__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .fld__i { height:44px; padding:0 14px; background:var(--surface-muted); border:1px solid transparent;
      border-radius:var(--r-field); box-shadow:var(--shadow-clay-inset); font:400 17px var(--font-sans); color:var(--content-fg); }
    .fld__i:focus { outline:0; border-color:var(--brand-400); box-shadow:var(--shadow-clay-inset), 0 0 0 3px var(--brand-100); }
    .fld__i--area { height:auto; padding:10px 14px; resize:vertical; font-family:var(--font-sans); }
    .fld__hint { font:400 15px var(--font-sans); color:var(--content-muted); }
    @media (max-width:760px){ .grid2 { grid-template-columns:1fr; } }
  `]
})
export class TripHireChallan implements OnInit, OnDestroy {
  private readonly fb = inject(FormBuilder);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly dialogs = inject(DialogService);
  private readonly auth = inject(AuthService);
  protected readonly acting = inject(ActingBranchService);
  private firstBranchRun = true;
  private readonly branchSwitch = effect(() => {
    this.acting.effectiveId();
    if (this.firstBranchRun) { this.firstBranchRun = false; return; }
    untracked(() => this.loadOpenManifests());
  });
  private readonly route = inject(ActivatedRoute);
  /** MSRTC's Finalize Manifest reuses this screen; the route says which flow's manifests it lists. */
  protected readonly flowType: FlowType = this.route.snapshot.data['flowType'] === 'MSRTC' ? 'MSRTC' : 'STANDARD';
  protected readonly isMsrtc = this.flowType === 'MSRTC';
  private readonly manifestService = inject(ManifestService);
  private readonly vehicleService = inject(VehicleService);
  private readonly masterData = inject(MasterDataService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly companyProfile = inject(CompanyProfileService);
  private readonly settingsService = inject(SettingsService);

  readonly manifest = signal<Manifest | null>(null);
  private readonly printLog = inject(PrintLogService);
  private readonly dialog = inject(MatDialog);
  readonly thcPrintCount = signal(0);
  private lastCountedManifest: string | null = null;
  private readonly loadThcCount = effect(() => {
    const m = this.manifest();
    if (!m || m.id === this.lastCountedManifest) return;
    this.lastCountedManifest = m.id;
    this.thcPrintCount.set(0);
    this.printLog.history('THC', m.id).subscribe({ next: (h) => this.thcPrintCount.set(h.count), error: () => undefined });
  });
  thcPrintHistory(): void {
    const m = this.manifest();
    if (!m) return;
    this.dialog.open<PrintHistoryDialog, PrintHistoryData>(PrintHistoryDialog, {
      data: { docType: 'THC', docRef: m.id, title: this.thcNumber(m) } });
  }
  readonly result = signal<DispatchManifestResponse | null>(null);
  readonly searching = signal(false);
  readonly dispatching = signal(false);
  readonly previewing = signal(false);
  /** Ids of payment modes that are `collectAtDelivery` but NOT `cashOnDelivery` — i.e. pure
   *  "To Pay" freight, the only figure the THC's To Pay Freight column carries. COD is cash
   *  the driver collects on delivery, not freight owed on the trip itself, so it's excluded. */
  readonly topayModeIds = signal<Set<string>>(new Set());
  readonly vehicleOptions = signal<SelectOption[]>([]);
  readonly addingVehicle = signal(false);
  readonly hiredVehicleIds = signal<Set<string>>(new Set());
  readonly vehicleIdValue = signal<string | null>(null);
  readonly savingVehicle = signal(false);
  readonly newVehicleNumber = new FormControl('', [Validators.required, Validators.maxLength(30)]);
  readonly newVehicleType = new FormControl<string>('TRUCK', Validators.required);
  readonly vehicleTypeOptions: SelectOption[] = ['TRUCK', 'TEMPO', 'PICKUP', 'VAN', 'AUTO', 'BIKE', 'SCOOTER', 'OTHER']
    .map((t) => ({ value: t, label: t.charAt(0) + t.slice(1).toLowerCase() }));
  readonly driverOptions = signal<SelectOption[]>([]);
  readonly openManifests = signal<Manifest[]>([]);
  readonly loadingManifests = signal(true);
  readonly branchNames = signal<Map<string, string>>(new Map());
  /** Same branches without the (CODE), for the printed document only. */
  private readonly printBranchNames = signal<Map<string, string>>(new Map());
  readonly branchCodes = signal<Map<string, string>>(new Map());
  /** Driver id -> {name, mobile} for the THC's own DRIVER MOBILE field — same
   *  `userDirectory()` lookup DRS Report/Detail already uses for the same reason
   *  (`userOptions()`'s Lookup has no mobile slot). */
  readonly driverDirectory = signal<Map<string, { name: string; mobile: string }>>(new Map());
  /** Company letterhead for the Manifest Finalization header (name/address/GST beside the logo) — same
   *  `CompanyProfileService` `consignment-print.util.ts` uses for the LR. */
  readonly companyLetterhead = signal<CompanyLetterhead | null>(null);
  readonly manifestShipments = signal<Shipment[]>([]);
  readonly loadingShipments = signal(false);
  /** Driver OTP — optional for now (direct request): sending/verifying it works
   *  end to end but doesn't block Dispatch. Still reset whenever the driver selection
   *  changes so a code issued for one driver is never shown as verified for another. */
  readonly sendingOtp = signal(false);
  readonly verifyingOtp = signal(false);
  readonly otpRequested = signal(false);
  readonly otpVerified = signal(false);
  readonly maskedMobile = signal('');
  readonly otpExpiresInMinutes = signal(5);
  readonly otpControl = new FormControl('', [Validators.pattern(/^\d{4}$/)]);
  /** Seconds left before Resend OTP is clickable again — starts at 15 on every successful
   *  send (first send or resend alike), ticks down once a second. */
  readonly resendCooldown = signal(0);
  private resendTimer: ReturnType<typeof setInterval> | null = null;
  /** Ids unchecked in "Shipments on this THC" — dropped from the row list right
   *  away, but not actually detached (ManifestService.removeShipment) until dispatch()
   *  fires, so unchecking causes no server-side change on its own. */
  readonly pendingRemovals = signal<string[]>([]);

  /** Company Settings > Shipment > Manual Status Override — read once at page load. */
  readonly manualOverrideEnabled = signal(false);
  /** Which row's "Change Status" form is open, if any — one at a time, same treatment
   *  the dispatch form itself gets. */
  readonly overridingShipment = signal<Shipment | null>(null);
  readonly overrideSaving = signal(false);
  readonly statusOptions: SelectOption[] = [
    { value: 'BOOKED', label: 'Booked' },
    { value: 'READY_FOR_MANIFEST', label: 'Ready For Manifest' },
    { value: 'MANIFEST_CREATED', label: 'Manifest Created (Manifest Creation)' },
    { value: 'DISPATCHED', label: 'Dispatched' },
    { value: 'IN_SCAN', label: 'In Scan / Received' },
    { value: 'OUT_FOR_DELIVERY', label: 'Out For Delivery' },
    { value: 'DELIVERED', label: 'Delivered' },
    { value: 'RETURNED', label: 'Returned' },
    { value: 'CANCELLED', label: 'Cancelled' }
  ];
  readonly overrideForm: FormGroup = this.fb.group({
    targetStatus: [null as string | null, Validators.required],
    reason: ['', Validators.required],
    deliveryUserId: [null as string | null],
    receiverName: ['']
  });

  readonly searchControl = new FormControl('');
  readonly form: FormGroup = this.fb.group({
    vehicleId: [null as string | null, Validators.required],
    driverName: ['', [Validators.required, Validators.maxLength(120)]],
    driverMobile: ['', [Validators.required, Validators.pattern(/^[0-9+\- ]{7,20}$/)]],
    departureTime: [this.nowLocalDateTime() as string | null],
    fuelCost: [null as number | null, Validators.min(0)],
    driverAdvance: [null as number | null, Validators.min(0)],
    tollAmount: [null as number | null, Validators.min(0)],
    otherAmount: [null as number | null, Validators.min(0)],
    hireCharge: [null as number | null, Validators.min(0)]
  });

  ngOnInit(): void {
    this.breadcrumb.set(this.isMsrtc
      ? [{ label: 'MSRTC' }, { label: 'Finalize Manifest' }]
      : [{ label: 'Operations' }, { label: 'Manifest Finalization' }]);
    this.form.get('vehicleId')!.valueChanges.subscribe((id) => this.vehicleIdValue.set(id));
    this.vehicleService.list(true).subscribe((v) => {
      this.hiredVehicleIds.set(new Set(v.filter((x) => x.hired).map((x) => x.id)));
      // Own fleet first, hired vehicles after, each marked so the two are easy to tell apart.
      const sorted = [...v].sort((a, b) => Number(!!a.hired) - Number(!!b.hired) || a.vehicleNumber.localeCompare(b.vehicleNumber));
      this.vehicleOptions.set(sorted.map((x) => ({ value: x.id, label: x.hired ? `${x.vehicleNumber} — Hired` : `${x.vehicleNumber} — Own fleet` })));
    });
    this.movementService.userOptions().subscribe((u) =>
      this.driverOptions.set(u.map((x) => ({ value: x.id, label: x.label }))));
    this.movementService.userDirectory().subscribe((m) => this.driverDirectory.set(m));
    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((c) => this.companyLetterhead.set(c));
    this.masterData.branchDirectory().subscribe((list) => {
      this.branchNames.set(new Map(list.map((b) =>
        [b.id, `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}`])));
      this.branchCodes.set(new Map(list.map((b) => [b.id, b.branchCode])));
      this.printBranchNames.set(new Map(list.map((b) => [b.id, branchPrintName(b)])));
    });
    this.masterData.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: ALL_ROWS, status: 'ACTIVE' }).subscribe((p) =>
      this.topayModeIds.set(new Set(p.content
        .filter((r) => r['collectAtDelivery'] === true && r['cashOnDelivery'] !== true)
        .map((r) => r.id))));
    // Digits-only, 4 chars max — strips anything a paste or a non-numeric keyboard slips
    // in, since the field itself (a plain text input) doesn't block that on its own.
    this.otpControl.valueChanges.subscribe((v) => {
      const digits = (v ?? '').replace(/\D/g, '').slice(0, 4);
      if (digits !== v) this.otpControl.setValue(digits, { emitEvent: false });
    });
    this.settingsService.get().subscribe({
      next: (d) => {
        const shipment = (d as { shipment?: { manualStatusOverrideEnabled?: boolean } })?.shipment;
        this.manualOverrideEnabled.set(shipment?.manualStatusOverrideEnabled === true);
      },
      error: () => this.manualOverrideEnabled.set(false)
    });
    this.loadOpenManifests();
    const manifestNumber = this.route.snapshot.queryParamMap.get('manifestNumber');
    if (manifestNumber) {
      this.searchControl.setValue(manifestNumber);
      this.search();
    }
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  /** A branch-bound user only ever sees their own branch's manifest creations; branch-less admins see all. */
  private branchScope(): { bookingBranchId?: string; flowType: FlowType } {
    const branchId = this.acting.effectiveId();
    return branchId ? { bookingBranchId: branchId, flowType: this.flowType } : { flowType: this.flowType };
  }

  loadOpenManifests(): void {
    this.loadingManifests.set(true);
    this.manifestService.list({ page: 0, size: ALL_ROWS, status: 'CREATED', sort: 'createdAt,desc', ...this.branchScope() }).subscribe({
      next: (p) => { this.openManifests.set(p.content); this.loadingManifests.set(false); },
      error: () => { this.openManifests.set([]); this.loadingManifests.set(false); }
    });
  }

  selectManifest(m: Manifest): void {
    this.manifest.set(m);
    this.result.set(null);
    this.resetOtpState();
    this.c('departureTime').setValue(this.nowLocalDateTime());
    this.loadManifestShipments(m);
  }

  search(): void {
    const query = this.searchControl.value?.trim();
    if (!query) return;
    this.searching.set(true);
    this.manifestService.list({ page: 0, size: 1, search: query, ...this.branchScope() }).subscribe({
      next: (p) => {
        this.searching.set(false);
        if (!p.content.length) { this.notify.error('No manifest found.'); return; }
        this.manifest.set(p.content[0]);
        this.result.set(null);
        this.resetOtpState();
        this.c('departureTime').setValue(this.nowLocalDateTime());
        this.loadManifestShipments(p.content[0]);
      },
      error: (e: HttpErrorResponse) => { this.searching.set(false); this.notify.error(e.error?.message ?? 'Search failed.'); }
    });
  }

  reset(): void {
    this.manifest.set(null);
    this.result.set(null);
    this.manifestShipments.set([]);
    this.pendingRemovals.set([]);
    this.form.reset();
    this.c('departureTime').setValue(this.nowLocalDateTime());
    this.resetOtpState();
  }

  /** `datetime-local` wants `YYYY-MM-DDTHH:mm` in the viewer's own local time, not UTC —
   *  `toISOString()` would silently shift the displayed value by the timezone offset. */
  private nowLocalDateTime(): string {
    const d = new Date();
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
  }

  private resetOtpState(): void {
    this.otpRequested.set(false);
    this.otpVerified.set(false);
    this.maskedMobile.set('');
    this.otpControl.reset();
    this.stopResendCooldown();
  }

  requestOtp(): void {
    const manifest = this.manifest();
    const driverUserId = this.c('driverUserId').value;
    if (!manifest || !driverUserId) return;
    this.sendingOtp.set(true);
    this.movementService.requestDispatchOtp(manifest.id, driverUserId).subscribe({
      next: (r) => {
        this.sendingOtp.set(false);
        this.otpRequested.set(true);
        this.otpVerified.set(false);
        this.maskedMobile.set(r.maskedMobile);
        this.otpExpiresInMinutes.set(r.expiresInMinutes);
        this.otpControl.reset();
        this.notify.success(`OTP sent to ${r.maskedMobile}.`);
        this.startResendCooldown();
      },
      error: (e: HttpErrorResponse) => { this.sendingOtp.set(false); this.notify.error(e.error?.message ?? 'Could not send OTP.'); }
    });
  }

  private startResendCooldown(): void {
    this.stopResendCooldown();
    this.resendCooldown.set(15);
    this.resendTimer = setInterval(() => {
      const next = this.resendCooldown() - 1;
      if (next <= 0) { this.stopResendCooldown(); return; }
      this.resendCooldown.set(next);
    }, 1000);
  }

  private stopResendCooldown(): void {
    if (this.resendTimer !== null) { clearInterval(this.resendTimer); this.resendTimer = null; }
    this.resendCooldown.set(0);
  }

  ngOnDestroy(): void {
    this.stopResendCooldown();
  }

  verifyOtp(): void {
    const manifest = this.manifest();
    const driverUserId = this.c('driverUserId').value;
    const otp = this.otpControl.value?.trim();
    if (!manifest || !driverUserId || !otp) return;
    this.verifyingOtp.set(true);
    this.movementService.verifyDispatchOtp(manifest.id, driverUserId, otp).subscribe({
      next: () => {
        this.verifyingOtp.set(false);
        this.otpVerified.set(true);
        this.notify.success('OTP verified.');
      },
      error: (e: HttpErrorResponse) => { this.verifyingOtp.set(false); this.notify.error(e.error?.message ?? 'Incorrect OTP.'); }
    });
  }

  private loadManifestShipments(m: Manifest): void {
    this.pendingRemovals.set([]);
    this.overridingShipment.set(null);
    this.loadingShipments.set(true);
    this.manifestService.shipments(m.id).subscribe({
      next: (s) => { this.manifestShipments.set(s); this.loadingShipments.set(false); },
      error: () => { this.manifestShipments.set([]); this.loadingShipments.set(false); }
    });
  }

  /** Drops the row locally only — no confirm, no server call. The shipment is actually
   *  detached at dispatch() time, right before the vehicle/driver are assigned. */
  protected unselectShipment(shipment: Shipment): void {
    this.manifestShipments.update((list) => list.filter((s) => s.id !== shipment.id));
    this.pendingRemovals.update((ids) => [...ids, shipment.id]);
  }

  protected oc(name: string): FormControl { return this.overrideForm.get(name) as FormControl; }

  /** Company-level opt-in plus COMPANY_ADMIN/BRANCH_MANAGER — see
   *  ShipmentService.overrideStatus's own doc for what this bypasses. */
  protected canOverrideStatus(): boolean {
    return this.manualOverrideEnabled() && this.auth.hasAnyRole(['COMPANY_ADMIN', 'BRANCH_MANAGER']);
  }

  readonly cancellingDispatched = signal(false);

  /** Company Admin, and only while every shipment that left on it is still on the road (the server
   *  checks again). `shipmentCount` also counts those already received at a hub. */
  protected canCancelDispatched(): boolean {
    const m = this.manifest();
    const list = this.manifestShipments();
    return m?.status === 'DISPATCHED' && !this.loadingShipments() && list.length > 0
      && list.length === m.shipmentCount && list.every((s) => s.status === 'DISPATCHED')
      && this.auth.hasAnyRole(['COMPANY_ADMIN']);
  }

  protected cancelDispatched(): void {
    const m = this.manifest();
    if (!m || this.cancellingDispatched()) return;
    const backTo = m.pickupToHub ? 'waiting at the customer'
      : `back at ${this.branchNames().get(m.bookingBranchId) ?? 'the sending branch'}`;
    this.dialogs.prompt({
      title: `Cancel manifest ${m.manifestNumber}?`,
      message: `Its ${m.shipmentCount} shipment(s) will show as ${backTo}, ready for a new manifest. This cannot be undone.`,
      label: 'Reason', placeholder: 'e.g. Wrong branch selected', confirmLabel: 'Yes, cancel manifest', danger: true, maxLength: 255
    }).subscribe((reason) => {
      if (!reason) return;
      this.cancellingDispatched.set(true);
      this.manifestService.cancelDispatched(m.id, reason).subscribe({
        next: () => {
          this.cancellingDispatched.set(false);
          this.notify.success(`Manifest ${m.manifestNumber} cancelled. Its shipments are ready for a new manifest.`);
          this.reset();
          this.loadOpenManifests();
        },
        error: (e: HttpErrorResponse) => {
          this.cancellingDispatched.set(false);
          this.notify.error(e.error?.message ?? 'Could not cancel the manifest.');
          // Most likely received in the meantime: show it as it is now.
          this.manifestService.get(m.id).subscribe({
            next: (fresh) => { this.manifest.set(fresh); this.loadManifestShipments(fresh); }, error: () => undefined
          });
        }
      });
    });
  }

  protected openOverride(shipment: Shipment): void {
    this.overrideForm.reset({ targetStatus: null, reason: '', deliveryUserId: null, receiverName: '' });
    this.overridingShipment.set(shipment);
  }

  protected submitOverride(): void {
    const shipment = this.overridingShipment();
    if (!shipment || this.overrideForm.invalid) { this.overrideForm.markAllAsTouched(); this.notify.error(shipment ? formProblems(this.overrideForm) : 'Pick a shipment first.'); return; }
    const v = this.overrideForm.getRawValue();
    this.overrideSaving.set(true);
    this.movementService.overrideStatus(shipment.id, {
      targetStatus: v.targetStatus, reason: v.reason,
      deliveryUserId: v.deliveryUserId || null, receiverName: v.receiverName || null
    }).subscribe({
      next: (r) => {
        this.overrideSaving.set(false);
        this.overridingShipment.set(null);
        this.manifestShipments.update((list) =>
          list.map((s) => s.id === shipment.id ? { ...s, status: r.shipment.status } : s));
        if (r.warning) this.notify.error(r.warning); else this.notify.success('Shipment status updated.');
      },
      error: (e: HttpErrorResponse) => {
        this.overrideSaving.set(false);
        this.notify.error(e.error?.message ?? 'Could not override status.');
      }
    });
  }

  protected isHiredSelected(): boolean {
    const id = this.vehicleIdValue();
    return !!id && this.hiredVehicleIds().has(id);
  }

  cancelAddVehicle(): void {
    this.addingVehicle.set(false);
    this.newVehicleNumber.reset('');
  }

  saveNewVehicle(): void {
    const number = (this.newVehicleNumber.value ?? '').trim().toUpperCase().replace(/\s+/g, '');
    if (!number) { this.newVehicleNumber.markAsTouched(); return; }
    this.savingVehicle.set(true);
    this.vehicleService.createHired(number, this.newVehicleType.value as VehicleType).subscribe({
      next: (v) => {
        this.savingVehicle.set(false);
        this.hiredVehicleIds.update((s) => new Set([...s, v.id]));
        this.vehicleOptions.update((o) => [...o, { value: v.id, label: `${v.vehicleNumber} — Hired` }]);
        this.form.patchValue({ vehicleId: v.id });
        this.cancelAddVehicle();
        this.notify.success(`Vehicle ${v.vehicleNumber} added and selected.`);
      },
      error: (e: HttpErrorResponse) => {
        this.savingVehicle.set(false);
        this.notify.error(e.status === 409 ? (e.error?.message ?? 'Vehicle number already exists.')
          : (e.error?.message ?? 'Could not add vehicle.'));
      }
    });
  }

  dispatch(): void {
    const manifest = this.manifest();
    if (!manifest || this.form.invalid) { this.form.markAllAsTouched(); this.notify.error(manifest ? formProblems(this.form) : 'Pick a manifest first.'); return; }
    this.dispatching.set(true);
    const removals = this.pendingRemovals();
    // Removals are only made after the question below, so a "no" leaves the manifest as it was.
    const removed$: Observable<unknown> = defer(() => removals.length
      ? forkJoin(removals.map((shipmentId) => this.manifestService.removeShipment(manifest.id, shipmentId)))
      : of(null));
    const listed = new Set(this.manifestShipments().map((s) => s.shipmentNumber));
    askAboutEwayBills(this.manifestService.ewayBillWarnings(manifest.id).pipe(
      map((warnings) => warnings.filter((w) => listed.has(w.shipmentNumber)))
    ), this.dialogs).pipe(
      filter(Boolean),
      switchMap(() => removed$),
      switchMap(() => {
        const v = this.form.getRawValue();
        return this.movementService.dispatch({
          manifestId: manifest.id, vehicleId: v.vehicleId,
          driverName: String(v.driverName).trim(), driverMobile: String(v.driverMobile).trim(),
          departureTime: v.departureTime ? new Date(v.departureTime).toISOString() : null,
          fuelCost: v.fuelCost, driverAdvance: v.driverAdvance,
          tollAmount: v.tollAmount, otherAmount: v.otherAmount,
          hireCharge: this.hiredVehicleIds().has(v.vehicleId) ? v.hireCharge : null
        });
      })
    ).subscribe({
      next: (r) => {
        this.dispatching.set(false);
        this.result.set(r);
        this.pendingRemovals.set([]);
        const dispatched: Manifest = {
          ...manifest, status: r.status, vehicleId: r.vehicleId, driverUserId: r.driverUserId,
          driverName: r.driverName, driverMobile: r.driverMobile,
          dispatchedAt: r.dispatchedAt, departureTime: r.departureTime,
          fuelCost: r.fuelCost, driverAdvance: r.driverAdvance,
          tollAmount: r.tollAmount, otherAmount: r.otherAmount, hireCharge: r.hireCharge
        };
        this.manifest.set(dispatched);
        this.notify.success(`Manifest ${r.manifestNumber} dispatched.`);
        this.loadOpenManifests();
        this.openThcTab(dispatched, this.manifestShipments());
        // Refresh so the tracking table (rendered once status !== 'CREATED') shows each
        // shipment's real post-dispatch status instead of the stale pre-dispatch snapshot.
        this.loadManifestShipments(dispatched);
      },
      error: (e: HttpErrorResponse) => { this.dispatching.set(false); this.notify.error(e.error?.message ?? 'Could not dispatch the manifest.'); },
      complete: () => this.dispatching.set(false)
    });
  }

  previewThc(): void {
    const m = this.manifest();
    if (!m || m.status === 'CREATED') return;
    this.previewing.set(true);
    this.manifestService.shipments(m.id).subscribe({
      next: (shipments) => { this.previewing.set(false); this.openThcTab(m, shipments); },
      error: () => { this.previewing.set(false); this.openThcTab(m, []); }
    });
  }

  private label(id: string | null | undefined, options: SelectOption[]): string {
    return options.find((o) => o.value === id)?.label ?? id ?? '—';
  }

  /** DIRECT_COMPANY_DELIVERY has no delivery branch — a real label for it beats a bare
   *  dash, same treatment ManifestCard/Manifest Creation's own print already give it. */
  protected manifestToLabel(m: Manifest): string {
    if (m.deliveryMode === 'DIRECT_COMPANY_DELIVERY') return 'Direct Company Delivery';
    return (m.deliveryBranchId ? this.branchNames().get(m.deliveryBranchId) : null) ?? '—';
  }

  /** TO on the printed Manifest Finalization: the destination without its (CODE). */
  private manifestPrintToLabel(m: Manifest): string {
    if (m.deliveryMode === 'DIRECT_COMPANY_DELIVERY') return 'Direct Company Delivery';
    return (m.deliveryBranchId ? this.printBranchNames().get(m.deliveryBranchId) : null) ?? '—';
  }

  private esc(s: string | null | undefined): string {
    return (s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  /** `Manifest Finalization/<booking-branch-code>/<DDMMYY dispatch date>/<manifestNumber's own random
   *  suffix>` — human-readable on paper, still unique without a new DB sequence. Falls back
   *  to "now" when there's no dispatch/departure time yet (a not-yet-dispatched preview). */
  private thcNumber(m: Manifest): string {
    const code = this.branchCodes().get(m.bookingBranchId) ?? 'NA';
    const dispatched = m.departureTime ?? m.dispatchedAt;
    const d = dispatched ? new Date(dispatched) : new Date();
    const dd = String(d.getDate()).padStart(2, '0');
    const mm = String(d.getMonth() + 1).padStart(2, '0');
    const yy = String(d.getFullYear()).slice(-2);
    const seq = m.manifestNumber.split('-').pop() ?? m.manifestNumber;
    return `Manifest Finalization/${code}/${dd}${mm}${yy}/${seq}`;
  }

  /** Mirrors the branded KTC-style Manifest Finalization layout. TO PAY FREIGHT only carries a
   *  figure for `topayModeIds` (collectAtDelivery, not cashOnDelivery) — see that signal's
   *  doc. INVOICE NO and E-WAY BILL NO were taken off the print on request (2027-01-01), and TO
   *  shows the destination without its (CODE). */
  private renderThcHtml(m: Manifest, shipments: Shipment[]): string {
    const topayIds = this.topayModeIds();
    const topayFreight = (s: Shipment): number | null => topayIds.has(s.paymentModeId) ? (s.netAmount ?? 0) : null;
    const qtyOf = (s: Shipment) => s.numberOfPackages ?? 0;
    const totalQty = shipments.reduce((sum, s) => sum + qtyOf(s), 0);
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
      <td class="right">${qtyOf(s)}</td>
      <td class="right">${s.chargeableWeight}</td>
      <td class="right">${topayFreight(s) ?? ''}</td>
    </tr>`).join('');
    const dispatched = m.departureTime ?? m.dispatchedAt;
    const dispatchedDate = dispatched ? new Date(dispatched) : null;
    const company = this.companyLetterhead();
    const companyNameRaw = company?.companyName ?? this.auth.companyName() ?? 'Manifest Finalization';
    const companyName = this.esc(companyNameRaw);
    const companyLogo = company?.logo ?? this.auth.companyLogo();
    const companyAddress = companyAddressLine(company);
    const companyGst = company?.gstNumber ?? null;
    const companyContact = company?.mobile ?? null;
    const driver = m.driverName ? { name: m.driverName, mobile: m.driverMobile || '—' } : this.driverDirectory().get(m.driverUserId ?? '');
    const thcNumber = this.thcNumber(m);
    const fuelCost = m.fuelCost ?? 0;
    const driverAdvance = m.driverAdvance ?? 0;
    const tollAmount = m.tollAmount ?? 0;
    const otherAmount = m.otherAmount ?? 0;
    const hireCharge = m.hireCharge ?? 0;
    const totalExpenses = fuelCost + driverAdvance + tollAmount + otherAmount + hireCharge;

    return `<!doctype html><html><head><meta charset="utf-8"><title>Manifest Finalization ${this.esc(m.manifestNumber)}</title>
      <style>
        * { box-sizing: border-box; }
        body { margin: 0; padding: 20px; background: #f3f3f3; font-family: Arial, Helvetica, sans-serif; color: #111; font-size: 12px; }
        .toolbar { width: 900px; margin: 0 auto 10px; }
        button { padding: 5px 12px; margin-right: 5px; border: 1px solid #000; background: #eee; cursor: pointer; font-size: 15px; }
        .challan { width: 900px; margin: auto; background: #fff; border: 1px solid #000; }
        .title { text-align: center; font-size: 18px; font-weight: bold; padding: 4px 0; border-bottom: 1px solid #000; }
        ${PRINT_HEADER_CSS}
        .head, .head .co, .head .lrbox { border-color: #000; border-width: 1px; }
        /* Bigger logo than the shared masthead's on this sheet (on request, 2027-01-02). */
        .head .logo .mark { max-height: 110px; }
        .head .logo .word { font-size: 30px; }
        .head .logo .swoosh { width: 190px; height: 14px; }
        .head .logo .tag { font-size: 13px; }
        .meta { display: grid; grid-template-columns: repeat(4, 1fr); border-bottom: 1px solid #000; }
        .meta div { padding: 4px 6px; border-right: 1px solid #000; }
        .meta div:nth-child(4n) { border-right: 0; }
        .label { font-weight: bold; display: block; }
        table { width: 100%; border-collapse: collapse; table-layout: fixed; }
        th, td { border-right: 1px solid #000; border-bottom: 1px solid #000; padding: 3px 4px; vertical-align: middle; min-height: 19px; word-wrap: break-word; overflow-wrap: break-word; }
        th:last-child, td:last-child { border-right: 0; }
        th { font-weight: bold; text-align: center; background: #fafafa; font-size: 11px; }
        td { font-size: 11px; }
        td.center, th.center { text-align: center; }
        td.right, th.right { text-align: right; }
        .c-sr { width: 30px; }
        .c-date { width: 75px; }
        .c-qty { width: 45px; }
        .c-weight, .c-freight { width: 75px; }
        .total-row td { font-weight: bold; min-height: 22px; }
        .footer { display: grid; grid-template-columns: 1fr 150px; min-height: 38px; }
        .footer-left { padding: 5px; border-right: 1px solid #000; }
        .footer-right { text-align: center; padding: 5px; font-weight: bold; }
        .signature { height: 22px; margin-top: 2px; }
        .terms { border-bottom: 1px solid #000; padding: 6px 8px; font-size: 11px; line-height: 13px; }
        .terms .label { display: block; margin-bottom: 2px; }
        .terms ol { margin: 0; padding-left: 14px; }
        .expenses { display: grid; grid-template-columns: repeat(5, 1fr); border-bottom: 1px solid #000; }
        .expenses div { padding: 4px 6px; border-right: 1px solid #000; }
        .expenses div:last-child { border-right: 0; }
        .expenses .total { font-weight: bold; }
        @media print {
          ${A4_PORTRAIT_SAFE_PRINT_CSS}
          .toolbar { display: none; }
          .challan { width: 100%; }
        }
        @media screen and (max-width: 950px) { .challan, .toolbar { width: 100%; overflow-x: auto; } }
      </style></head><body>

      <div class="toolbar">
        <button onclick="window.print()">Print</button>
        <button onclick="window.print()">Download PDF</button>
      </div>

      <div class="challan">
        <div class="title">TRIP HIRE CHALLAN</div>

        ${renderPrintHeader(
          { companyName: companyNameRaw, companyLogo, companyAddress, companyGst, companyContact, companyWebsite: null },
          { label: 'Manifest No', value: thcNumber, barcodeValue: thcNumber }
        )}

        <div class="meta">
          <div><span class="label">DATE</span>${dispatchedDate ? this.esc(dispatchedDate.toLocaleDateString('en-GB')) : '—'}</div>
          <div><span class="label">TIME</span>${dispatchedDate ? this.esc(dispatchedDate.toLocaleTimeString()) : '—'}</div>
          <div><span class="label">FROM</span>${this.esc(m.pickupFromName || (this.branchNames().get(m.bookingBranchId) ?? '—'))}</div>
          <div><span class="label">TO</span>${this.esc(this.manifestPrintToLabel(m))}</div>
          <div><span class="label">VEHICLE NO</span>${this.esc(this.label(m.vehicleId, this.vehicleOptions()))}</div>
          <div><span class="label">DRIVER NAME</span>${this.esc(m.driverName || this.label(m.driverUserId, this.driverOptions()))}</div>
          <div><span class="label">DRIVER MOBILE</span>${this.esc(driver?.mobile) || '—'}</div>
          <div><span class="label">QTY (PKGS)</span>${m.totalPackages}</div>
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
            <th class="c-qty">QTY</th>
            <th class="c-weight">WEIGHT</th>
            <th class="c-freight">TO PAY<br>FREIGHT</th>
          </tr></thead>
          <tbody>${rows || '<tr><td colspan="10" class="center">No shipments</td></tr>'}</tbody>
          <tfoot><tr class="total-row">
            <td colspan="7" class="right">Total</td>
            <td class="right">${totalQty}</td>
            <td class="right">${totalWeight}</td>
            <td class="right">${totalFreight}</td>
          </tr></tfoot>
        </table>

        ${totalExpenses > 0 ? `<div class="expenses">
          <div><span class="label">FUEL COST</span>${fuelCost || '—'}</div>
          <div><span class="label">DRIVER ADVANCE</span>${driverAdvance || '—'}</div>
          <div><span class="label">TOLL</span>${tollAmount || '—'}</div>
          <div><span class="label">OTHER</span>${otherAmount || '—'}</div>
          ${hireCharge ? `<div><span class="label">VEHICLE HIRE</span>${hireCharge}</div>` : ''}
          <div class="total"><span class="label">TOTAL EXPENSES</span>${totalExpenses}</div>
        </div>` : ''}

        <div class="terms">
          <span class="label">TERMS &amp; CONDITIONS</span>
          <ol>
            ${transportTermsEnglish(companyName).map((t) => `<li>${t}</li>`).join('')}
          </ol>
        </div>

        <div class="footer">
          <div class="footer-left"><strong>${companyName}</strong></div>
          <div class="footer-right">SIGNATURE<div class="signature"></div></div>
        </div>
      </div>
    </body></html>`;
  }

  private openThcTab(m: Manifest, shipments: Shipment[]): void {
    const win = window.open('', '_blank');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to preview the Manifest Finalization.'); return; }
    this.printLog.printWindow(win, this.renderThcHtml(m, shipments), 'THC', m.id, this.thcNumber(m),
      (count) => this.thcPrintCount.set(count));
  }
}
