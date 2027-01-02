import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal, effect, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { catchError, map } from 'rxjs/operators';
import { Subscription, forkJoin, of } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { CompanyProfileService, CompanyLetterhead } from '@features/company/company-profile.service';
import { companyAddressLine } from '@features/shipment/consignment-print.util';
import { renderDrsHtml } from './drs-print.util';
import { MatDialog } from '@angular/material/dialog';
import { PrintLogService } from '@features/print-log/print-log.service';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { findByScan, matchesScan } from '@features/shipment/shipment-label-print.util';
import { ShipmentService } from '@features/shipment/shipment.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { VehicleService } from '@features/manifest/vehicle.service';
import { isSameCity } from './same-city.util';
import { ShipmentMovementService } from './shipment-movement.service';
import { Shipment, MovementOutcome } from '@core/models/shipment.model';
import { branchLabel } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';
import { formProblems, notFoundOr } from '@shared/utils/error-reason.util';

/** Generate DRS — two steps: tick shipments on the worklist (a bar at the bottom of the screen
 *  keeps the count and **Next: driver details** in view), then the DRS form replaces the list.
 *  **Worklist**: every shipment that can go on a DRS from here, in a single list: the
 *  branch's IN_SCAN shipments, a hub's own received stock when the branch is a hub, and
 *  Direct Company Delivery shipments (no delivery branch, so company-wide), tagged "Direct".
 *  Tick rows or scan a shipment no./AWB.
 *  **Panel**: running count and total actual weight, driver, optional vehicle/vendor, Generate
 *  DRS. Once generated, the same panel shows the result and Print DRS until "Start next DRS".
 *  **Print DRS**: the preview tab opens automatically (`window.open` + `document.write`, no
 *  PDF service) and carries its own Print and Download PDF buttons; "Print DRS" here reopens it.
 *  "To collect", on screen and in print, only shows a figure for a `collectAtDelivery` payment
 *  mode (TO_PAY / COD) — a PAID or TBB row is money the driver isn't collecting. */
@Component({
  selector: 'app-out-for-delivery',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiLoader, UiButton, UiInput, UiSelect],
  template: `
    <div class="page">
      <header class="page__head" data-tour="out-for-delivery-head">
        <div>
          <h1 class="text-h1">Generate DRS</h1>
          <p class="text-caption">Pick shipments, add the driver, generate.</p>
        </div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
        </div>
      </header>

      <div class="desk">
        @if (step() === 'pick' && !outcomes().length) {
        <section class="app-card list" aria-label="Shipments waiting for DRS">
          <div class="scanbar">
            <div class="scanwrap">
              <input class="scan" type="text" aria-label="Scan or type shipment number" placeholder="Scan or type shipment no., then Enter" autocomplete="off"
                     [formControl]="scanControl" (keydown.enter)="$event.preventDefault(); onScanEnter()"
                     (keydown.arrowdown)="$event.preventDefault(); moveActive(1)" (keydown.arrowup)="$event.preventDefault(); moveActive(-1)"
                     (keydown.escape)="scanControl.reset('')" />
            </div>
            <button type="button" class="scan-add" (click)="onScanEnter()">Add</button>
          </div>

          @if (loadFailed()) {
            <p class="warn" role="alert">Some shipments could not be loaded. Press Refresh to try again.</p>
          }
          @if (loading()) {
            <app-loader [minHeight]="160" caption="Loading…" />
          } @else if (!shipments().length) {
            @if (!loadFailed()) { <p class="empty">Nothing waiting — every received shipment is already on DRS.</p> }
          } @else {
            <p class="waiting" role="status">{{ scanText().trim() ? visible().length + ' of ' + shipments().length + ' match' : shipments().length + ' waiting' }}</p>
            @if (!visible().length) { <p class="empty">No waiting shipment matches "{{ scanText().trim() }}". Press Enter to check its status.</p> } @else {
            <div class="tbl__wrap">
              <table class="tbl">
                <thead>
                  <tr>
                    <th class="tbl__check"><input type="checkbox" [attr.aria-label]="selectAllLabel()" [title]="selectAllLabel()" [checked]="allSelected()" (change)="toggleAll($event)" /></th>
                    <th>Shipment</th>
                    <th>Receiver</th>
                    <th class="tbl--right">Qty</th>
                    <th class="tbl--right">Actual wt.</th>
                    <th class="tbl--right">To collect</th>
                  </tr>
                </thead>
                <tbody>
                  @for (s of visible(); track s.id; let i = $index) {
                    <tr [class.on]="isSelected(s.id)" [class.active]="i === activeIdx()" (click)="toggleOne(s.id)">
                      <td class="tbl__check"><input type="checkbox" [attr.aria-label]="'Select ' + s.shipmentNumber" [checked]="isSelected(s.id)" (click)="$event.stopPropagation()" (change)="toggleOne(s.id)" /></td>
                      <td class="nowrap"><strong>{{ s.shipmentNumber }}</strong>@if (isDirect(s)) { <span class="tag" title="Direct Company Delivery">Direct</span> }@if (s.status === 'BOOKED') { <span class="tag" title="Booked at this hub, not on a manifest">Booked here</span> }</td>
                      <td>{{ s.receiverName }}<span class="sub">{{ s.receiverContact }}</span></td>
                      <td class="tbl--right">{{ s.numberOfPackages ?? '—' }}</td>
                      <td class="tbl--right nowrap">{{ s.actualWeight != null ? s.actualWeight + ' kg' : '—' }}</td>
                      <td class="tbl--right nowrap"><strong>{{ collects(s) ? money(s.netAmount ?? 0) : '—' }}</strong><span class="sub">{{ paymentLabel(s) }}</span></td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            }
          }
        </section>
        @if (selectedIds().size) {
          <div class="nextbar" role="region" aria-label="Selected shipments">
            <span class="nextbar__sum"><strong>{{ selectedIds().size }} shipment{{ selectedIds().size === 1 ? '' : 's' }}</strong> · {{ totalWeight() }}</span>
            <app-button icon="arrow_forward" (pressed)="step.set('details')">Next: driver details</app-button>
          </div>
        }
        } @else {
        <aside class="app-card panel" aria-label="This DRS">
          @if (outcomes().length) {
            <div class="df" role="status">
              <h2 class="text-h3" [class.ok]="successCount()" [class.bad]="!successCount()">{{ successCount() ? 'DRS generated' : 'DRS not generated' }}</h2>
              @if (successCount() && drsNumber()) { <p class="text-caption">DRS No. <span class="mono">{{ drsNumber() }}</span></p> }
              <p class="text-caption">{{ successCount() }} of {{ outcomes().length }} assigned</p>
              <div class="ol">
                @for (o of outcomes(); track o.reference) {
                  <div [class.ok]="o.success" [class.bad]="!o.success">{{ o.reference }}@if (o.message) { <span class="sub">{{ o.message }}</span> }</div>
                }
              </div>
              @if (printableShipments().length) {
                <app-button class="wide" icon="print" (pressed)="printDrs()">{{ drsPrintCount() ? 'Reprint DRS (' + drsPrintCount() + ')' : 'Print DRS' }}</app-button>
                @if (drsNumber() && drsPrintCount()) {
                  <app-button class="wide" variant="stroked" icon="history" (pressed)="drsPrintHistory()">Print History</app-button>
                }
              }
              <app-button class="wide" variant="stroked" (pressed)="startNext()">{{ successCount() ? 'Start next DRS' : 'Back' }}</app-button>
            </div>
          } @else {
            <form [formGroup]="form" (ngSubmit)="assign()" class="df">
              <button type="button" class="link back" (click)="step.set('pick')">← Back to shipments</button>
              <h2 class="text-h3">This DRS</h2>
              <div class="totals">
                <div><span class="num">{{ selectedIds().size }}</span><span class="sub">shipments</span></div>
                <div><span class="num">{{ totalWeight() }}</span><span class="sub">total weight</span></div>
              </div>
              <app-input [control]="c('deliveryPersonName')" label="Driver name" [required]="true" placeholder="Enter driver name" [maxLength]="120" />
              <app-input [control]="c('deliveryPersonMobile')" type="tel" [mobile]="true" label="Driver contact no." [required]="true" placeholder="e.g. 9876543210" />
              <app-select [control]="c('vehicleId')" label="Vehicle (optional)" [options]="vehicleOptions()" placeholder="Select vehicle" [allowEmpty]="true" emptyLabel="None" />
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
                @if (isHiredSelected()) {
                  <app-input [control]="c('hireCharge')" type="number" [min]="0" label="Vehicle charge (optional)" placeholder="0.00" />
                }
                @if (canAddVehicle) {
                  <button type="button" class="link" (click)="addingVehicle.set(true)">Vehicle not in list? Add vehicle</button>
                }
              }
              <app-select [control]="c('vendorId')" label="Vendor (optional)" [options]="vendorOptions()" placeholder="No vendor" [allowEmpty]="true" emptyLabel="None" />
              <app-button class="wide" type="submit" [loading]="assigning()" [disabled]="!selectedIds().size || addingVehicle()">{{ selectedIds().size ? 'Generate DRS (' + selectedIds().size + ')' : 'Select shipments first' }}</app-button>
            </form>
          }
        </aside>
        }
      </div>
    </div>
  `,
  styles: [`
    .head-actions { display:flex; flex-wrap:wrap; align-items:flex-end; gap:10px; }
    .desk { display:flex; flex-wrap:wrap; align-items:flex-start; gap:20px; }
    .list { flex:1 1 100%; min-width:0; padding-bottom:72px; }
    .panel { flex:0 1 560px; min-width:0; padding:20px; margin:0 auto; }
    /* Step 1 → 2: stays at the bottom of the screen while the list scrolls, so Next is never at the end of 300 rows. */
    .nextbar { position:sticky; bottom:12px; flex:1 1 100%; display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:12px;
      margin-top:-60px; padding:10px 16px; border-radius:var(--r-card); background:var(--surface); box-shadow:0 4px 18px rgba(0,0,0,.18); border:1px solid var(--surface-border); }
    .nextbar__sum { font:400 17px var(--font-sans); color:var(--content-fg); }
    .back { margin-top:0; }
    .scanbar { display:flex; gap:8px; padding:16px; }
    .scanwrap { position:relative; flex:1; min-width:0; }
    .scan { width:100%; height:50px; box-sizing:border-box; padding:0 16px; border:2px solid var(--content-fg); border-radius:var(--r-field); background:var(--surface); font:500 17px var(--font-sans); color:var(--content-fg); }
    .scan::placeholder { color:var(--content-muted); }
    .scan:focus { outline:0; border-color:var(--brand-600); box-shadow:0 0 0 3px var(--brand-100); }
    .scan-add { height:50px; padding:0 22px; border:0; border-radius:var(--r-field); background:var(--content-fg); color:var(--surface); font:600 17px var(--font-sans); cursor:pointer; }
    .sub { display:block; font:400 14px var(--font-sans); color:var(--content-muted); }
    .waiting { margin:0; padding:0 16px 12px; font:400 15px var(--font-sans); color:var(--content-muted); }
    .warn { margin:0 16px 12px; padding:10px 14px; border-radius:var(--r-field); background:var(--warning-bg); color:var(--content-fg); font:500 15px var(--font-sans); }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:32px 20px; }
    .tbl__wrap { overflow-x:auto; border-radius:0 0 var(--r-card) var(--r-card); }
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
    .tag { margin-left:6px; padding:2px 8px; border-radius:var(--r-pill); border:1px solid var(--accent); color:var(--accent); font:600 12px var(--font-sans); }
    .df { display:flex; flex-direction:column; gap:16px; }
    .df h2, .df p { margin:0; }
    .totals { display:grid; grid-template-columns:1fr 1fr; gap:12px; padding-bottom:16px; border-bottom:1px solid var(--surface-border); }
    .newveh { display:flex; flex-direction:column; gap:12px; padding:14px; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .newveh__bar { display:flex; flex-wrap:wrap; justify-content:flex-end; gap:8px; }
    .link { align-self:flex-start; margin-top:-8px; padding:6px 0; border:0; background:none; color:var(--link); font:600 15px var(--font-sans); cursor:pointer; text-decoration:underline; }
    .num { display:block; font:700 26px/1.2 var(--font-sans); color:var(--content-fg); font-variant-numeric:tabular-nums; }
    .wide { display:block; }
    .wide ::ng-deep .app-btn { width:100%; height:50px; justify-content:center; }
    .ol { display:flex; flex-direction:column; gap:8px; max-height:240px; overflow:auto; font:500 16px var(--font-sans); }
    .ok { color:var(--success); color:color-mix(in srgb, var(--success) 70%, var(--content-fg)); }
    .bad { color:var(--danger); }
    .mono { font:600 16px var(--font-mono, ui-monospace, monospace); color:var(--content-fg); }
  `]
})
export class OutForDelivery implements OnInit, OnDestroy {
  private readonly fb = inject(FormBuilder);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly auth = inject(AuthService);
  private readonly shipmentService = inject(ShipmentService);
  private readonly masterData = inject(MasterDataService);
  private readonly vehicleService = inject(VehicleService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly companyProfile = inject(CompanyProfileService);

  protected readonly acting = inject(ActingBranchService);
  /** Own branch, or — for a branch-less admin — the branch/hub picked in "Act as". */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  /** The effective branch is a HUB: the worklist then also has the hub's own received stock. */
  private readonly hubIds = signal<Set<string>>(new Set());
  readonly isHub = computed(() => { const id = this.acting.effectiveId(); return !!id && this.hubIds().has(id); });
  /** Company letterhead for the DRS header — same `CompanyProfileService` the LR and Manifest Finalization
   *  prints use, so every printed document shares one masthead. */
  readonly companyLetterhead = signal<CompanyLetterhead | null>(null);

  readonly loading = signal(true);
  /** At least one part of the worklist failed to load, so the list may be incomplete. */
  readonly loadFailed = signal(false);
  private loadSub: Subscription | null = null;
  readonly assigning = signal(false);
  /** Two steps: tick shipments, then Next opens the driver form in place of the list. */
  readonly step = signal<'pick' | 'details'>('pick');
  readonly shipments = signal<Shipment[]>([]);
  /** Booked at this hub for another city: not listed (they wait for a manifest), but scanning one puts it on the DRS. */
  private bookedForAway: Shipment[] = [];
  readonly userOptions = signal<SelectOption[]>([]);
  readonly vehicleOptions = signal<SelectOption[]>([]);
  readonly vendorOptions = signal<SelectOption[]>([]);
  private readonly hiredVehicleIds = signal<Set<string>>(new Set());
  readonly addingVehicle = signal(false);
  readonly savingVehicle = signal(false);
  readonly newVehicleNumber = new FormControl('', [Validators.required, Validators.maxLength(30)]);
  readonly newVehicleCharge = new FormControl<number | null>(null, Validators.min(0));
  readonly newVehicleNote = new FormControl('', Validators.maxLength(500));
  private readonly permissions = inject(PermissionService);
  /** Same rule the backend applies to adding a vehicle. */
  protected readonly canAddVehicle = this.permissions.hasAnyRole([AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER])
    || this.permissions.hasPermission('VEHICLE_CREATE');
  readonly scanControl = new FormControl('');
  readonly scanText = signal('');
  readonly activeIdx = signal(-1);
  /** The rows on screen: everything, or only those whose number or AWB contains what was typed, or whose label was scanned. */
  readonly visible = computed(() => {
    const q = this.scanText().trim().toLowerCase();
    if (!q) return this.shipments();
    return this.shipments().filter((s) => s.shipmentNumber.toLowerCase().includes(q) || (s.trackingNumber ?? '').toLowerCase().includes(q) || matchesScan(s, q));
  });
  readonly paymentModeOptions = signal<SelectOption[]>([]);
  /** Ids of payment modes flagged `collectAtDelivery` (TO_PAY / COD) — the only ones the
   *  DRS's Amount column shows a figure for; see the class doc for why. */
  readonly collectAtDeliveryModeIds = signal<Set<string>>(new Set());
  private readonly branchNames = signal<Map<string, string>>(new Map());
  /** Branch printed on the DRS — follows the "Act as" picker. */
  readonly branchLabel = computed(() => this.branchNames().get(this.acting.effectiveId() ?? '') ?? '');
  readonly outcomes = signal<MovementOutcome[]>([]);
  readonly drsNumber = signal<string | null>(null);
  private readonly printLog = inject(PrintLogService);
  private readonly dialog = inject(MatDialog);
  readonly drsPrintCount = signal(0);
  drsPrintHistory(): void {
    const no = this.drsNumber();
    if (!no) return;
    this.dialog.open<PrintHistoryDialog, PrintHistoryData>(PrintHistoryDialog, { data: { docType: 'DRS', docRef: no, title: no } });
  }
  readonly printableShipments = signal<Shipment[]>([]);
  readonly successCount = computed(() => this.outcomes().filter((o) => o.success).length);
  readonly selectedIds = signal<Set<string>>(new Set());
  /** Actual weight of the ticked shipments; "—" if any of them has none, rather than a short total. */
  readonly totalWeight = computed(() => {
    const picked = this.selectedIds();
    const weights = this.shipments().filter((s) => picked.has(s.id)).map((s) => s.actualWeight);
    if (weights.some((w) => w == null)) return '—';
    return `${weights.reduce<number>((sum, w) => sum + (w ?? 0), 0).toLocaleString('en-IN', { maximumFractionDigits: 3 })} kg`;
  });
  /** What the header checkbox ticks — never a row the filter hides. Direct shipments are company-wide, so where the branch has
   *  its own shipments "select all" leaves the Direct ones to be ticked deliberately. */
  private readonly bulkIds = computed(() => {
    const own = this.visible().filter((s) => !this.isDirect(s));
    return (own.length ? own : this.visible()).map((s) => s.id);
  });
  readonly selectAllLabel = computed(() =>
    this.visible().some((s) => !this.isDirect(s)) ? 'Select all branch shipments (not Direct)' : 'Select all shipments');
  readonly allSelected = computed(() => {
    const picked = this.selectedIds();
    return this.bulkIds().length > 0 && this.bulkIds().every((id) => picked.has(id));
  });

  /** Delivery User OTP — optional, same "sending/verifying works end to end but doesn't
   *  block the action" stance THC's driver OTP takes. Reset whenever the delivery user
   *  selection changes so a code issued for one is never shown as verified for another. */
  readonly sendingOtp = signal(false);
  readonly verifyingOtp = signal(false);
  readonly otpRequested = signal(false);
  readonly otpVerified = signal(false);
  readonly maskedMobile = signal('');
  readonly otpExpiresInMinutes = signal(5);
  readonly otpControl = new FormControl('', [Validators.pattern(/^\d{4}$/)]);
  /** Seconds left before Resend OTP is clickable again — same Manifest Finalization convention. */
  readonly resendCooldown = signal(0);
  private resendTimer: ReturnType<typeof setInterval> | null = null;

  readonly form: FormGroup = this.fb.group({
    deliveryPersonName: ['', [Validators.required, Validators.maxLength(120)]],
    deliveryPersonMobile: ['', [Validators.required, Validators.pattern(/^[0-9+\- ]{7,20}$/)]],
    vehicleId: [null as string | null],
    vendorId: [null as string | null],
    hireCharge: [null as number | null, Validators.min(0)]
  });

  constructor() {
    let first = true;
    effect(() => {
      this.acting.effectiveId();
      if (first) { first = false; return; }
      untracked(() => this.load());
    });
  }

  ngOnInit(): void {
    this.scanControl.valueChanges.subscribe((v) => { this.scanText.set(v ?? ''); this.activeIdx.set(-1); });
    this.breadcrumb.set([{ label: 'Operations' }, { label: 'DRS' }]);
    this.movementService.userOptions().subscribe((u) =>
      this.userOptions.set(u.map((x) => ({ value: x.id, label: x.label }))));
    this.vehicleService.list(true).subscribe((v) => {
      this.hiredVehicleIds.set(new Set(v.filter((x) => x.hired).map((x) => x.id)));
      this.vehicleOptions.set(v.map((x) => ({ value: x.id, label: x.hired ? `${x.vehicleNumber} — Hired` : x.vehicleNumber })));
    });
    // A charge is agreed for one vehicle; it must not carry over to the next one picked.
    this.c('vehicleId').valueChanges.subscribe(() => this.c('hireCharge').reset(null));
    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((c) => this.companyLetterhead.set(c));
    this.masterData.options('payment-modes').subscribe((o) => this.paymentModeOptions.set(o));
    this.masterData.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: ALL_ROWS, status: 'ACTIVE' }).subscribe((p) =>
      this.collectAtDeliveryModeIds.set(new Set(p.content.filter((r) => r['collectAtDelivery'] === true).map((r) => r.id))));
    this.masterData.branchDirectory().subscribe((list) => {
      this.branchNames.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`])));
      this.hubIds.set(new Set(list.filter((b) => b.branchType === 'HUB').map((b) => b.id)));
      this.vendorOptions.set(list.filter((b) => b.branchType === 'PICKUP_DELIVERY_PARTNER')
        .map((b) => ({ value: b.id, label: `${branchLabel(b)}` })));
      if (this.isHub()) this.load();
    });
    // Digits-only, 4 chars max — strips anything a paste or a non-numeric keyboard slips
    // in, since the field itself (a plain text input) doesn't block that on its own.
    this.otpControl.valueChanges.subscribe((v) => {
      const digits = (v ?? '').replace(/\D/g, '').slice(0, 4);
      if (digits !== v) this.otpControl.setValue(digits, { emitEvent: false });
    });
    this.load();
  }

  ngOnDestroy(): void {
    this.loadSub?.unsubscribe();
    this.stopResendCooldown();
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  protected isHiredSelected(): boolean {
    const id = this.c('vehicleId').value;
    return !!id && this.hiredVehicleIds().has(id);
  }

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
      error: (e: HttpErrorResponse) => {
        this.savingVehicle.set(false);
        this.notify.error(e.error?.message ?? 'Could not add vehicle.');
      }
    });
  }

  protected isDirect(s: Shipment): boolean { return !s.deliveryBranchId && s.status === 'IN_SCAN'; }
  protected collects(s: Shipment): boolean { return this.collectAtDeliveryModeIds().has(s.paymentModeId); }
  protected paymentLabel(s: Shipment): string {
    return this.paymentModeOptions().find((o) => o.value === s.paymentModeId)?.label ?? '—';
  }
  protected money(n: number): string { return '₹' + n.toLocaleString('en-IN', { maximumFractionDigits: 2 }); }

  load(): void {
    const id = this.myBranchId;
    this.loading.set(true);
    this.loadFailed.set(false);
    this.selectedIds.set(new Set());
    this.step.set('pick');
    const page = { page: 0, size: ALL_ROWS };
    const queries = [
      ...(id ? [{ ...page, deliveryBranchId: id, status: 'IN_SCAN' }] : []),
      ...(id && this.isHub() ? [{ ...page, currentLocationId: id, unassignedDeliveryBranch: true, status: 'READY_FOR_MANIFEST' }] : []),
      { ...page, unassignedDeliveryBranch: true, status: 'IN_SCAN' },
      // Booked at this hub's own counter (its own, or on behalf of a branch), for delivery in its own city.
      ...(id && this.isHub() ? [{ ...page, currentLocationId: id, unassignedDeliveryBranch: true, awaitingPickup: false, status: 'BOOKED' }] : [])
    ];
    // One part failing must not hide the others. Dropping the previous load keeps a slow reply
    // for the old branch from replacing the new branch's list.
    this.loadSub?.unsubscribe();
    this.loadSub = forkJoin(queries.map((q) =>
      this.shipmentService.list(q).pipe(map((p) => p.content as Shipment[] | null), catchError(() => of(null)))
    )).subscribe((parts) => {
      const rows = parts.flatMap((p) => p ?? []);
      const away = (s: Shipment) => s.status === 'BOOKED' && !isSameCity(s.fromCity, s.toCity);
      this.bookedForAway = rows.filter(away);
      this.shipments.set(rows.filter((s) => !away(s)));
      this.loadFailed.set(parts.some((p) => p === null));
      this.loading.set(false);
    });
  }

  /** Leaves the result panel for the form; a DRS that went through also clears the driver. */
  startNext(): void {
    if (this.successCount()) this.form.reset();
    this.outcomes.set([]);
    this.step.set('pick');
  }

  /** Ticking a filtered row finishes that search, exactly like scanning it: the box is cleared
   *  so the next scan doesn't get appended to the old text. */
  toggleOne(id: string): void {
    const row = this.shipments().find((s) => s.id === id);
    if (row && this.scanText().trim() && !this.selectedIds().has(id)) { this.pick(row); return; }
    const next = new Set(this.selectedIds());
    if (next.has(id)) next.delete(id); else next.add(id);
    this.selectedIds.set(next);
  }

  toggleAll(event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    const next = new Set(this.selectedIds());
    if (checked) this.bulkIds().forEach((id) => next.add(id));
    else this.visible().forEach((s) => next.delete(s.id));
    this.selectedIds.set(next);
  }

  isSelected(id: string): boolean { return this.selectedIds().has(id); }

  private resetOtpState(): void {
    this.otpRequested.set(false);
    this.otpVerified.set(false);
    this.maskedMobile.set('');
    this.otpControl.reset();
    this.stopResendCooldown();
  }

  requestOtp(): void {
    const deliveryUserId = this.c('deliveryUserId').value;
    if (!deliveryUserId) return;
    this.sendingOtp.set(true);
    this.movementService.requestDeliveryOtp(deliveryUserId).subscribe({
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

  verifyOtp(): void {
    const deliveryUserId = this.c('deliveryUserId').value;
    const otp = this.otpControl.value?.trim();
    if (!deliveryUserId || !otp) return;
    this.verifyingOtp.set(true);
    this.movementService.verifyDeliveryOtp(deliveryUserId, otp).subscribe({
      next: () => {
        this.verifyingOtp.set(false);
        this.otpVerified.set(true);
        this.notify.success('OTP verified.');
      },
      error: (e: HttpErrorResponse) => { this.verifyingOtp.set(false); this.notify.error(e.error?.message ?? 'Incorrect OTP.'); }
    });
  }

  /** Arrow keys in the scan box move the highlight through the filtered rows. */
  moveActive(delta: number): void {
    const n = this.visible().length;
    if (!n || !this.scanText().trim()) return;
    this.activeIdx.set(this.activeIdx() < 0 ? (delta > 0 ? 0 : n - 1) : (this.activeIdx() + delta + n) % n);
  }

  /** A scanned shipment is ticked and moved to the top, so the latest scan is always in view. */
  pick(s: Shipment): void {
    if (this.selectedIds().has(s.id)) this.notify.info(`${s.shipmentNumber} is already on this DRS.`);
    else this.notify.success(`${s.shipmentNumber} added to DRS.`);
    this.selectedIds.update((set) => new Set([...set, s.id]));
    this.shipments.update((rows) => [s, ...rows.filter((r) => r.id !== s.id)]);
    this.scanControl.reset('');
  }

  /** Enter: the highlighted row; else an exact number; else a lone partial match; else say why not. */
  onScanEnter(): void {
    const n = (this.scanControl.value ?? '').trim();
    if (!n) return;
    const q = n.toLowerCase();
    const rows = this.visible();
    const hit = rows[this.activeIdx()]
      ?? findByScan(rows, q)
      ?? (rows.length === 1 ? rows[0] : undefined);
    if (hit) { this.pick(hit); return; }
    const away = rows.length ? undefined : findByScan(this.bookedForAway, q);
    if (away) { this.pick(away); return; }
    if (rows.length) { this.notify.info(`${rows.length} shipments match "${n}" — pick one from the list.`); return; }
    this.shipmentService.getByTrackingNumber(n).subscribe({
      next: (s) => this.notify.error(`${s.shipmentNumber} is ${String(s.status).split('_').join(' ').toLowerCase()} — only received (IN SCAN) shipments at this branch can go on a DRS.`),
      error: (err: unknown) => this.notify.error(notFoundOr(`No shipment found for "${n}".`, err))
    });
    this.scanControl.reset('');
  }

  assign(): void {
    if (!this.selectedIds().size) { this.form.markAllAsTouched(); this.notify.error('Select at least one shipment first.'); return; }
    if (this.form.invalid) { this.form.markAllAsTouched(); this.notify.error(formProblems(this.form)); return; }
    const v = this.form.getRawValue();
    const shipmentIds = Array.from(this.selectedIds());
    const selected = this.shipments().filter((s) => shipmentIds.includes(s.id));
    this.assigning.set(true);
    this.movementService.outForDelivery({
      shipmentIds,
      deliveryPersonName: String(v.deliveryPersonName).trim(), deliveryPersonMobile: String(v.deliveryPersonMobile).trim(),
      vehicleId: v.vehicleId, vendorId: v.vendorId,
      hireCharge: this.isHiredSelected() ? v.hireCharge : null
    }).subscribe({
      next: (r) => {
        this.assigning.set(false);
        this.outcomes.set(r.results);
        this.drsNumber.set(r.drsNumber);
        this.drsPrintCount.set(0);
        const assignedNumbers = new Set(r.results.filter((o) => o.success).map((o) => o.reference));
        this.printableShipments.set(selected.filter((s) => assignedNumbers.has(s.shipmentNumber)));
        this.deliveryUserLabel = `${String(v.deliveryPersonName).trim()} · ${String(v.deliveryPersonMobile).trim()}`;
        if (r.failureCount) this.notify.error(`${r.failureCount} of ${r.results.length} could not be assigned.`);
        else this.notify.success(`${r.successCount} shipment(s) assigned.`);
        this.selectedIds.set(new Set());
        this.load();
        if (this.printableShipments().length) this.printDrs();
      },
      error: (e: HttpErrorResponse) => { this.assigning.set(false); this.notify.error(e.error?.message ?? 'Could not assign.'); }
    });
  }

  private deliveryUserLabel = '';

  private label(id: string | null | undefined, options: SelectOption[]): string {
    return options.find((o) => o.value === id)?.label ?? id ?? '—';
  }

  printDrs(): void {
    const rows = this.printableShipments();
    if (!rows.length) return;
    const win = window.open('', '_blank', 'width=800,height=900');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the DRS.'); return; }
    const company = this.companyLetterhead();
    const collectIds = this.collectAtDeliveryModeIds();
    const html = renderDrsHtml({
      rows: rows.map((s) => ({
        shipmentNumber: s.shipmentNumber, senderName: s.senderName, receiverName: s.receiverName,
        receiverContact: s.receiverContact, fromCity: s.fromCity, toCity: s.toCity,
        paymentLabel: this.label(s.paymentModeId, this.paymentModeOptions()),
        collectAmount: collectIds.has(s.paymentModeId) ? (s.netAmount ?? 0) : null
      })),
      drsNumber: this.drsNumber() ?? '—',
      branchLabel: this.branchLabel(),
      deliveryUserLabel: this.deliveryUserLabel,
      dateLabel: new Date().toLocaleDateString('en-GB'),
      companyName: company?.companyName ?? this.auth.companyName() ?? '',
      companyLogo: company?.logo ?? this.auth.companyLogo() ?? null,
      companyAddress: companyAddressLine(company),
      companyGst: company?.gstNumber ?? null,
      companyContact: company?.mobile ?? null
    });
    const drsNo = this.drsNumber();
    if (drsNo) this.printLog.printWindow(win, html, 'DRS', drsNo, drsNo, (count) => this.drsPrintCount.set(count));
    else { win.document.write(html); win.document.close(); win.focus(); }
  }
}
