import { ChangeDetectionStrategy, Component, OnDestroy, OnInit, computed, inject, signal, effect, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute } from '@angular/router';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { catchError, map } from 'rxjs/operators';
import { forkJoin, of } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { CompanyProfileService, CompanyLetterhead } from '@features/company/company-profile.service';
import { companyAddressLine } from '@features/shipment/consignment-print.util';
import { renderDrsHtml } from './drs-print.util';
import { MatDialog } from '@angular/material/dialog';
import { PrintLogService } from '@features/print-log/print-log.service';
import { PrintHistoryDialog, PrintHistoryData } from '@features/print-log/print-history-dialog';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { ShipmentService } from '@features/shipment/shipment.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { VehicleService } from '@features/manifest/vehicle.service';
import { ShipmentMovementService } from './shipment-movement.service';
import { Shipment, MovementOutcome } from '@core/models/shipment.model';
import { RouteIllustration } from '@shared/components/illustrations/route-illustration';
import { branchLabel } from '@shared/utils/branch-label.util';

/** Out For Delivery — every IN_SCAN shipment at my branch is listed and selectable up
 *  front (direct request: "without delivery partner selection all pending delivery
 *  shipment should be visible"), independent of whether a Delivery User is picked yet.
 *  Check off shipments, pick the Delivery User, optionally assign a Vehicle/Fuel
 *  Cost/Delivery Charge and verify a Delivery User OTP, then Generate DRS — the same
 *  Vehicle/Fuel Cost/OTP-verification shape Manifest Finalization's own Dispatch action
 *  uses (`trip-hire-challan.ts`), adapted to a delivery user instead of a driver+
 *  manifest (there is still no separate DRS/batch table to hang vehicle/fuel/OTP state
 *  off before Generate DRS runs — see `ShipmentService.assignOutForDelivery`'s own doc).
 *  OTP verification is optional, same "does not gate the action" stance THC's own
 *  driver OTP takes.
 *  **Print DRS**: once Generate DRS succeeds, the DRS preview tab opens automatically
 *  (`window.open` + `document.write`, no PDF service, no new endpoint) with the assigned
 *  batch as a Delivery Run Sheet — every field it needs (tracking no., receiver, contact,
 *  payment mode, amount) is already on the list-row `Shipment` this page holds before
 *  assigning. That tab carries its own Print and Download PDF buttons (both
 *  `window.print()` — "Save as PDF" in the browser's print dialog *is* the PDF export).
 *  "Print DRS" on this page just reopens the same tab. The Amount column on the DRS
 *  itself only shows a figure for a `collectAtDelivery` payment mode (TO_PAY / COD) — a
 *  PAID or TBB row is money the delivery boy isn't collecting, so it prints blank and
 *  the footer total only adds up what's actually being collected on the round. */
@Component({
  selector: 'app-out-for-delivery',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiCard, UiLoader, UiButton, UiInput, UiSelect, RouteIllustration],
  template: `
    <div class="page">
      <header class="page__head" data-tour="out-for-delivery-head">
        <div class="page__head-row">
          <app-route-illustration class="page__head-ill" [size]="52" />
          <div><h1 class="text-h1">DRS</h1>
          <p class="text-caption">Assign received shipments to a delivery user.</p></div>
        </div>
        <div class="head-actions">
          @if (myBranchId || directMode()) {
            <div class="scanwrap">
              <input class="scan" type="text" placeholder="Shipment no. + Enter to add to DRS" autocomplete="off"
                     [formControl]="scanControl" (keydown.enter)="$event.preventDefault(); onScanEnter()"
                     (keydown.arrowdown)="$event.preventDefault(); moveActive(1)" (keydown.arrowup)="$event.preventDefault(); moveActive(-1)"
                     (keydown.escape)="scanText.set('')" />
              @if (suggestions().length) {
                <ul class="sugg">
                  @for (s of suggestions(); track s.id; let i = $index) {
                    <li [class.sugg--on]="i === activeIdx()" (mousedown)="$event.preventDefault(); pick(s)">
                      <strong>{{ s.shipmentNumber }}</strong>
                      <span class="sugg__sub">{{ s.receiverName }}@if (s.toCity) { · {{ s.toCity }} }</span>
                    </li>
                  }
                </ul>
              }
            </div>
          }
          <app-act-as-branch />
          @if (myBranchId) {
            <app-button [variant]="!directMode() && !hubMode() ? 'primary' : 'stroked'" (pressed)="setMode('branch')">My Branch</app-button>
            <app-button [variant]="hubMode() ? 'primary' : 'stroked'" (pressed)="setMode('hub')">Hub Shipments</app-button>
            <app-button [variant]="directMode() ? 'primary' : 'stroked'" (pressed)="setMode('direct')">Direct Company Delivery</app-button>
          }
          <app-button variant="stroked" icon="refresh" (pressed)="load()">Refresh</app-button>
        </div>
      </header>

      @if (!myBranchId && !directMode()) {
        <app-card><p class="empty">No branch assigned — ask an admin.</p></app-card>
      } @else {
        <app-card title="Shipments" [subtitle]="hubMode() ? 'Shipments received at this hub, waiting to be delivered straight from here on a DRS.' : directMode() ? 'Direct Company Delivery shipments waiting to go on DRS — no delivery branch involved.' : 'IN_SCAN shipments waiting to go on DRS at your branch.'">
          @if (loading()) {
            <app-loader [minHeight]="120" caption="Loading…" />
          } @else if (!shipments().length) {
            <p class="empty">Nothing waiting — every received shipment is already on DRS.</p>
          } @else {
            <div class="tbl__wrap">
              <table class="tbl">
                <thead>
                  <tr>
                    <th><input type="checkbox" [checked]="allSelected()" (change)="toggleAll($event)" /></th>
                    <th>#</th>
                    <th>Shipment No.</th>
                    <th>Receiver</th>
                    <th>Contact</th>
                    <th>From Branch → To Branch</th>
                    <th>From City → To City</th>
                    <th class="tbl--right">Amount</th>
                  </tr>
                </thead>
                <tbody>
                  @for (s of shipments(); track s.id; let i = $index) {
                    <tr>
                      <td><input type="checkbox" [checked]="isSelected(s.id)" (change)="toggleOne(s.id)" /></td>
                      <td>{{ i + 1 }}</td>
                      <td>{{ s.shipmentNumber }}</td>
                      <td>{{ s.receiverName }}</td>
                      <td>{{ s.receiverContact }}</td>
                      <td>{{ branchNames().get(s.bookingBranchId) || '—' }} → {{ s.deliveryBranchId ? (branchNames().get(s.deliveryBranchId) || '—') : 'Direct Company Delivery' }}</td>
                      <td>{{ s.fromCity || '—' }} → {{ s.toCity || '—' }}</td>
                      <td class="tbl--right">{{ s.netAmount ?? 0 }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </app-card>

        @if (shipments().length) {
          <app-card title="Assign Delivery Person & Vehicle">
            <form [formGroup]="form" (ngSubmit)="assign()" class="df">
              <div class="grid2">
                <app-select [control]="c('vehicleId')" label="Vehicle" [options]="vehicleOptions()" placeholder="Select vehicle" [allowEmpty]="true" emptyLabel="None" />
                <app-input [control]="c('deliveryPersonName')" label="Driver" placeholder="Enter driver name" [maxLength]="120" />
                <app-input [control]="c('deliveryPersonMobile')" type="tel" label="Driver Contact No." placeholder="e.g. 9876543210" [maxLength]="20" />
                <app-select [control]="c('vendorId')" label="Vendor (optional)" [options]="vendorOptions()" placeholder="No vendor" [allowEmpty]="true" emptyLabel="None" />
              </div>

              <div class="df__bar">
                <app-button type="submit" icon="directions_run" [loading]="assigning()" [disabled]="!selectedIds().size">Generate DRS</app-button>
              </div>
            </form>
          </app-card>
        }

        @if (outcomes().length) {
          <app-card [title]="'Result (' + successCount() + ' of ' + outcomes().length + ' assigned)'">
            @if (drsNumber()) { <p class="text-caption">DRS No. <span class="mono">{{ drsNumber() }}</span></p> }
            <div class="ol">
              @for (o of outcomes(); track o.reference) {
                <div class="ol__row" [class.ol__row--fail]="!o.success">
                  <span>{{ o.reference }}</span>
                  @if (o.message) { <span class="text-caption">— {{ o.message }}</span> }
                </div>
              }
            </div>
            @if (printableShipments().length) {
              <div class="df__bar">
                <app-button variant="stroked" icon="print" (pressed)="printDrs()">{{ drsPrintCount() ? 'Reprint DRS (' + drsPrintCount() + ')' : 'Print DRS' }}</app-button>
                @if (drsNumber() && drsPrintCount()) {
                  <app-button variant="stroked" icon="history" (pressed)="drsPrintHistory()">Print History</app-button>
                }
              </div>
            }
          </app-card>
        }
      }
    </div>
  `,
  styles: [`
    .head-actions { display:flex; align-items:center; gap:8px; }
    .df { display:flex; flex-direction:column; gap:16px; }
    .df__bar { display:flex; justify-content:flex-end; gap:10px; }
    .grid2 { display:grid; grid-template-columns:1fr 1fr; gap:16px 20px; }
    .otp { display:flex; flex-wrap:wrap; align-items:flex-end; gap:12px; padding:12px; background:var(--surface-muted); border-radius:var(--r-field); }
    .otp app-input { min-width:160px; }
    .otp__ok { font:600 17px var(--font-sans); color:var(--success-600, #1a7f37); }
    .ol { display:flex; flex-direction:column; gap:6px; }
    .ol__row { display:flex; align-items:center; gap:8px; font:400 16px var(--font-sans); color:var(--success-600, #16a34a); }
    .ol__row--fail { color:var(--danger-600, #dc2626); }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .tbl__wrap { overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .scanwrap { position:relative; }
    .sugg { position:absolute; z-index:30; top:44px; left:0; right:0; margin:0; padding:4px; list-style:none; background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field); box-shadow:0 8px 24px rgba(0,0,0,.14); max-height:280px; overflow:auto; }
    .sugg li { display:flex; flex-direction:column; gap:2px; padding:8px 10px; border-radius:6px; cursor:pointer; font:500 15px var(--font-sans); }
    .sugg li:hover, .sugg--on { background:var(--surface-muted); }
    .sugg__sub { font:400 13px var(--font-sans); color:var(--content-muted); }
    .scan { height:40px; min-width:260px; padding:0 12px; border:1px solid var(--surface-border); border-radius:var(--r-field); background:var(--surface); font:500 15px var(--font-sans); color:var(--content-fg); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tbl--right { text-align:right; }
    .mono { font:600 16px var(--font-mono, ui-monospace); color:var(--content-fg); }
    @media (max-width:760px){ .grid2 { grid-template-columns:1fr; } }
  `]
})
export class OutForDelivery implements OnInit, OnDestroy {
  private readonly fb = inject(FormBuilder);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly route = inject(ActivatedRoute);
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
  /** Direct Company Delivery shipments have no delivery branch at all, so they never show
   *  up under "my branch" — this switches the worklist to every such IN_SCAN shipment
   *  company-wide instead. Defaults on for a caller with no own branch (e.g. a pure
   *  COMPANY_ADMIN), since "my branch" would otherwise have nothing to show them. */
  readonly directMode = signal(!this.acting.effectiveId());
  /** Hub delivery: shipments received (in-scanned) at this hub with no delivery branch,
   *  delivered from here instead of going on another Manifest Creation. */
  readonly hubMode = signal(false);
  /** The effective branch is a HUB: "My Branch" then also lists the hub's own received stock. */
  private readonly hubIds = signal<Set<string>>(new Set());
  readonly isHub = computed(() => { const id = this.acting.effectiveId(); return !!id && this.hubIds().has(id); });
  /** Company letterhead for the DRS header — same `CompanyProfileService` the LR and Manifest Finalization
   *  prints use, so every printed document shares one masthead. */
  readonly companyLetterhead = signal<CompanyLetterhead | null>(null);

  readonly loading = signal(true);
  readonly assigning = signal(false);
  readonly shipments = signal<Shipment[]>([]);
  readonly userOptions = signal<SelectOption[]>([]);
  readonly vehicleOptions = signal<SelectOption[]>([]);
  readonly vendorOptions = signal<SelectOption[]>([]);
  readonly scanControl = new FormControl('');
  readonly scanText = signal('');
  readonly activeIdx = signal(-1);
  /** Shipments on the list (not already on this DRS) whose number or AWB contains what was typed. */
  readonly suggestions = computed(() => {
    const q = this.scanText().trim().toLowerCase();
    if (!q) return [];
    const picked = this.selectedIds();
    return this.shipments()
      .filter((s) => !picked.has(s.id) && (s.shipmentNumber.toLowerCase().includes(q) || (s.trackingNumber ?? '').toLowerCase().includes(q)))
      .slice(0, 8);
  });
  readonly paymentModeOptions = signal<SelectOption[]>([]);
  /** Ids of payment modes flagged `collectAtDelivery` (TO_PAY / COD) — the only ones the
   *  DRS's Amount column shows a figure for; see the class doc for why. */
  readonly collectAtDeliveryModeIds = signal<Set<string>>(new Set());
  readonly branchLabel = signal('');
  /** Branch id -> "Name (CODE)" for the worklist's From Branch / To Branch column — same
   *  `branchDirectory()` lookup Manifest Creation/Manifest Finalization already use for the same reason. */
  readonly branchNames = signal<Map<string, string>>(new Map());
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
  readonly allSelected = computed(() =>
    this.shipments().length > 0 && this.selectedIds().size === this.shipments().length);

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
    vendorId: [null as string | null]
  });

  constructor() {
    let first = true;
    effect(() => {
      const id = this.acting.effectiveId();
      if (first) { first = false; return; }
      untracked(() => {
        this.directMode.set(!id);
        this.hubMode.set(false);
        this.load();
      });
    });
  }

  ngOnInit(): void {
    this.scanControl.valueChanges.subscribe((v) => { this.scanText.set(v ?? ''); this.activeIdx.set(-1); });
    this.breadcrumb.set([{ label: 'Operations' }, { label: 'DRS' }]);
    this.movementService.userOptions().subscribe((u) =>
      this.userOptions.set(u.map((x) => ({ value: x.id, label: x.label }))));
    this.vehicleService.list(true).subscribe((v) =>
      this.vehicleOptions.set(v.map((x) => ({ value: x.id, label: x.vehicleNumber }))));
    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((c) => this.companyLetterhead.set(c));
    this.masterData.options('payment-modes').subscribe((o) => this.paymentModeOptions.set(o));
    this.masterData.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: 100, status: 'ACTIVE' }).subscribe((p) =>
      this.collectAtDeliveryModeIds.set(new Set(p.content.filter((r) => r['collectAtDelivery'] === true).map((r) => r.id))));
    this.masterData.branchDirectory().subscribe((list) => {
      this.branchNames.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`])));
      this.hubIds.set(new Set(list.filter((b) => b.branchType === 'HUB').map((b) => b.id)));
      this.vendorOptions.set(list.filter((b) => b.branchType === 'PICKUP_DELIVERY_PARTNER')
        .map((b) => ({ value: b.id, label: `${branchLabel(b)}` })));
      if (this.isHub()) this.load();
      if (this.myBranchId) {
        const b = list.find((x) => x.id === this.myBranchId);
        this.branchLabel.set(b ? `${branchLabel(b)}` : '');
        // A hub's received shipments (READY_FOR_MANIFEST, no delivery branch) belong on "My Branch"
        // too — the operator picks DRS here or Manifest Creation, so both must see the same stock.
      }
    });
    // In Scan at a hub links here with ?tab=hub: open straight on the hub's own shipments.
    if (this.route.snapshot.queryParamMap.get('tab') === 'hub') this.hubMode.set(true);
    // Digits-only, 4 chars max — strips anything a paste or a non-numeric keyboard slips
    // in, since the field itself (a plain text input) doesn't block that on its own.
    this.otpControl.valueChanges.subscribe((v) => {
      const digits = (v ?? '').replace(/\D/g, '').slice(0, 4);
      if (digits !== v) this.otpControl.setValue(digits, { emitEvent: false });
    });
    this.load();
  }

  ngOnDestroy(): void {
    this.stopResendCooldown();
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  protected setMode(mode: 'branch' | 'hub' | 'direct'): void {
    this.directMode.set(mode === 'direct');
    this.hubMode.set(mode === 'hub');
    this.load();
  }

  load(): void {
    if (!this.myBranchId && !this.directMode()) return;
    if (this.hubMode() && !this.myBranchId) return;
    this.loading.set(true);
    this.selectedIds.set(new Set());
    const hubStock = { page: 0, size: 100, currentLocationId: this.myBranchId!, unassignedDeliveryBranch: true, status: 'READY_FOR_MANIFEST' };
    const branchStock = { page: 0, size: 100, deliveryBranchId: this.myBranchId!, status: 'IN_SCAN' };
    const source$ = this.hubMode()
      ? this.shipmentService.list(hubStock).pipe(map((p) => p.content))
      : this.directMode()
      ? this.shipmentService.list({ page: 0, size: 100, unassignedDeliveryBranch: true, status: 'IN_SCAN' }).pipe(map((p) => p.content))
      : this.isHub()
      ? forkJoin([this.shipmentService.list(branchStock), this.shipmentService.list(hubStock)])
          .pipe(map(([a, b]) => [...a.content, ...b.content]))
      : this.shipmentService.list(branchStock).pipe(map((p) => p.content));
    source$.subscribe({
      next: (rows) => { this.shipments.set(rows); this.loading.set(false); },
      error: () => { this.shipments.set([]); this.loading.set(false); }
    });
  }

  toggleOne(id: string): void {
    const next = new Set(this.selectedIds());
    if (next.has(id)) next.delete(id); else next.add(id);
    this.selectedIds.set(next);
  }

  toggleAll(event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    this.selectedIds.set(checked ? new Set(this.shipments().map((s) => s.id)) : new Set());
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

  /** Header scan box: a shipment no. (or AWB) + Enter ticks that shipment on the list; if it is not
   *  ready for DRS at this branch, says why instead of silently ignoring it. */
  moveActive(delta: number): void {
    const n = this.suggestions().length;
    if (!n) return;
    this.activeIdx.set((this.activeIdx() + delta + n) % n);
  }

  pick(s: Shipment): void {
    this.selectedIds.update((set) => new Set([...set, s.id]));
    this.notify.success(`${s.shipmentNumber} added to DRS.`);
    this.scanControl.reset('');
  }

  /** Enter: the highlighted suggestion; else an exact number; else a lone partial match; else say why not. */
  onScanEnter(): void {
    const list = this.suggestions();
    const idx = this.activeIdx();
    if (idx >= 0 && list[idx]) { this.pick(list[idx]); return; }
    const q = (this.scanControl.value ?? '').trim().toLowerCase();
    const exact = this.shipments().find((s) => s.shipmentNumber.toLowerCase() === q || (s.trackingNumber ?? '').toLowerCase() === q);
    if (!exact && list.length === 1) { this.pick(list[0]); return; }
    this.addByNumber();
  }

  addByNumber(): void {
    const n = (this.scanControl.value ?? '').trim();
    if (!n) return;
    const q = n.toLowerCase();
    const hit = this.shipments().find((s) => s.shipmentNumber.toLowerCase() === q || (s.trackingNumber ?? '').toLowerCase() === q);
    if (hit) {
      if (this.selectedIds().has(hit.id)) {
        this.notify.info(`${hit.shipmentNumber} is already on this DRS.`);
      } else {
        this.selectedIds.update((s) => new Set([...s, hit.id]));
        this.notify.success(`${hit.shipmentNumber} added to DRS.`);
      }
      this.scanControl.reset('');
      return;
    }
    this.shipmentService.getByTrackingNumber(n).subscribe({
      next: (s) => this.notify.error(`${s.shipmentNumber} is ${String(s.status).split('_').join(' ').toLowerCase()} — only received (IN SCAN) shipments at this branch can go on a DRS.`),
      error: () => this.notify.error(`No shipment found for "${n}".`)
    });
    this.scanControl.reset('');
  }

  assign(): void {
    if (this.form.invalid || !this.selectedIds().size) { this.form.markAllAsTouched(); return; }
    const v = this.form.getRawValue();
    const shipmentIds = Array.from(this.selectedIds());
    const selected = this.shipments().filter((s) => shipmentIds.includes(s.id));
    this.assigning.set(true);
    this.movementService.outForDelivery({
      shipmentIds,
      deliveryPersonName: String(v.deliveryPersonName).trim(), deliveryPersonMobile: String(v.deliveryPersonMobile).trim(),
      vehicleId: v.vehicleId, vendorId: v.vendorId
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
        shipmentNumber: s.shipmentNumber, ewayBillNumber: s.ewayBillNumber, receiverName: s.receiverName,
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
