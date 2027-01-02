import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal, effect, untracked } from '@angular/core';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router } from '@angular/router';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { Observable, of } from 'rxjs';
import { catchError, debounceTime, distinctUntilChanged, map, switchMap } from 'rxjs/operators';
import { MatIconModule } from '@angular/material/icon';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { AuthService } from '@core/auth/auth.service';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { FlowType, Manifest, MovementOutcome, Shipment } from '@core/models/shipment.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ShipmentService } from '@features/shipment/shipment.service';
import { findByScan } from '@features/shipment/shipment-label-print.util';
import { ShipmentMovementService } from './shipment-movement.service';
import { markShipmentReceived, packageCount, receivedSplit, recordPackageScan, scannedLabels } from './package-scan.util';
import { ManifestCard } from './components/manifest-card';
import { ScannerIllustration } from '@shared/components/illustrations/scanner-illustration';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { branchLabel } from '@shared/utils/branch-label.util';
import { ALL_ROWS } from '@core/models/page.model';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ScrollEndDirective } from '@shared/directives/scroll-end.directive';
import { UiSelect } from '@shared/components/ui-select/ui-select';
import { PENDING_PAGE_SIZE, filterPendingManifests, fromBranchOptions, nextShownCount } from './pending-manifest-filter.util';
import { withReason } from '@shared/utils/error-reason.util';

/** In Scan — Scan (by Manifest No. / Shipment No. / AWB(tracking) No., top of page — the
 *  operator's primary action) then the Pending Manifests worklist (DISPATCHED manifests
 *  bound for my branch, awaiting receipt). Receiving branch defaults to the signed-in
 *  user's own branch, the same "no picker, my own branch" pattern shipment-create uses
 *  for Booking Branch. What happens next to a received (IN_SCAN) shipment lives on its
 *  own page — see Pending Delivery.
 *
 *  Picking a manifest (Manifest Finalization action button, or typing its number into Scan)
 *  opens package-by-package scanning of that manifest's pending shipments: every package
 *  sticker (`<AWB>-NNN`) is scanned and counted per shipment. Finish sends all pending
 *  shipments plus the scanned labels; the server receives only fully scanned shipments and
 *  puts the rest on a shortage ticket with their counts ("allow and report"). Scanning a single
 *  Shipment No./AWB directly (`runScan`) is unaffected — that flow already only ever
 *  submits the one number the operator physically scanned. */
@Component({
  selector: 'app-in-scan',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, MatIconModule, UiCard, UiLoader, UiButton, UiInput, UiSelect, ScrollEndDirective, ManifestCard, ScannerIllustration, StatusBadge],
  template: `
    <div class="page">
      <header class="page__head" data-tour="in-scan-head">
        <div class="page__head-row">
          <app-scanner-illustration class="page__head-ill" [size]="52" />
          <div><h1 class="text-h1">{{ heading }}</h1>
          <p class="text-caption">Receive shipments dispatched to {{ myBranchLabel() }}.</p></div>
        </div>
        <app-act-as-branch />
        @if (myBranchId) {
          <app-button variant="stroked" icon="refresh" (pressed)="loadPendingManifests()">Refresh</app-button>
        }
      </header>

      @if (!myBranchId) {
        <app-card><p class="empty">{{ acting.canAct() ? 'Pick a branch or hub above to receive as.' : 'No branch assigned — ask an admin.' }}</p></app-card>
      } @else if (receivingManifest(); as rm) {
        <app-card>
          <div class="mh">
            <div><strong>{{ rm.manifestNumber }}</strong>
              <span class="text-caption">{{ rm.pickupFromName || branchNames().get(rm.bookingBranchId) || '—' }} → {{ (rm.deliveryBranchId ? branchNames().get(rm.deliveryBranchId) : null) || '—' }} &nbsp;·&nbsp; Scan the sticker of every package. Shipments with a package not scanned stay pending and go on a shortage ticket.</span></div>
            <app-button variant="stroked" icon="close" (pressed)="cancelReceive()">Cancel</app-button>
          </div>
        </app-card>

        <app-card title="Remark / Photo (optional)" subtitle="Applied to every shipment received below.">
          <div class="row">
            <app-input [control]="remarkControl" label="Remark" placeholder="e.g. box damaged, seal broken" />
            <input type="file" aria-label="Photo (optional)" accept="image/jpeg,image/png,image/webp,image/heic" (change)="onPhotoSelected($event)" />
            @if (selectedPhoto(); as f) {
              <span class="text-caption">{{ f.name }}</span>
              <app-button variant="stroked" icon="close" (pressed)="clearPhoto()">Remove</app-button>
            }
          </div>
        </app-card>

        <app-card title="Scan packages" [subtitle]="rm.pickupToHub ? 'Scan the barcode on each package label.' : 'Scan the barcode on each package label, or tick a shipment below to receive all its packages.'">
          <div class="row">
            <app-input [control]="packageScanControl" label="Package sticker" placeholder="Scan label barcode" (keydown.enter)="onPackageScan()" />
            <app-button icon="qr_code_scanner" (pressed)="onPackageScan()">Scan</app-button>
            <span class="text-caption">{{ packageProgress().scanned }} of {{ packageProgress().total }} packages scanned</span>
          </div>
        </app-card>

        <app-card title="Shipments on this Manifest">
          @if (loadingReceivingShipments()) {
            <app-loader [minHeight]="100" caption="Loading…" />
          } @else if (!receivingManifestShipments().length) {
            <p class="empty">Nothing to receive — every shipment on this manifest is already In Scan.</p>
          } @else {
            <div class="tbl__wrap">
              <table class="tbl">
                <thead>
                  <tr><th><label class="pick">@if (!rm.pickupToHub) { <input type="checkbox" aria-label="Receive every shipment" [checked]="allReceived()" (change)="toggleAll()" /> } Packages</label></th><th>#</th><th>Shipment No.</th><th>Sender → Receiver</th><th>From Branch → To Branch</th><th>From City → To City</th><th class="tbl--right">Weight</th><th>Status</th></tr>
                </thead>
                <tbody>
                  @for (s of receivingRows(); track s.id; let i = $index) {
                    <tr [class.tr--pick]="!rm.pickupToHub" [class.tr--done]="scannedOf(s) === countOf(s)" (click)="toggleShipment(s)">
                      <td><label class="pick" (click)="$event.stopPropagation()">
                        @if (!rm.pickupToHub) { <input type="checkbox" [attr.aria-label]="'Receive ' + s.shipmentNumber" [checked]="scannedOf(s) === countOf(s)" (change)="toggleShipment(s)" /> }
                        <strong>{{ scannedOf(s) }} / {{ countOf(s) }}</strong></label></td>
                      <td>{{ i + 1 }}</td>
                      <td>{{ s.shipmentNumber }}</td>
                      <td>{{ s.senderName }} → {{ s.receiverName }}</td>
                      <td>{{ branchNames().get(s.bookingBranchId) || '—' }} → {{ branchNames().get(s.deliveryBranchId ?? '') || '—' }}</td>
                      <td>{{ s.fromCity || '—' }} → {{ s.toCity || '—' }}</td>
                      <td class="tbl--right">{{ s.chargeableWeight }} kg</td>
                      <td>
                        @if (scannedOf(s) === countOf(s)) { <app-status-badge value="SCANNED" label="All scanned" tone="success" /> }
                        @else { <app-status-badge value="PENDING" label="Pending" tone="warning" /> }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <div class="df__bar">
              <app-button icon="done_all" [loading]="scanning()" [disabled]="!packageProgress().scanned" (pressed)="confirmReceive()">
                Finish In Scan ({{ packageProgress().complete }} of {{ receivingManifestShipments().length }} shipments complete)
              </app-button>
            </div>
          }
        </app-card>
      } @else {
        <app-card title="Scan" subtitle="Manifest No. or Shipment No.">
          <div class="row">
            <app-input [control]="scanControl" label="Manifest / Shipment No." placeholder="MFT-… / SHP-…" (keydown.enter)="scanOne()" />
            <app-button icon="qr_code_scanner" [loading]="scanning()" (pressed)="scanOne()">Scan</app-button>
          </div>
          <div class="row row--sub">
            <app-input [control]="remarkControl" label="Remark (optional)" placeholder="e.g. box damaged, seal broken" />
            <input type="file" aria-label="Photo (optional)" accept="image/jpeg,image/png,image/webp,image/heic" (change)="onPhotoSelected($event)" />
            @if (selectedPhoto(); as f) {
              <span class="text-caption">{{ f.name }}</span>
              <app-button variant="stroked" icon="close" (pressed)="clearPhoto()">Remove</app-button>
            }
          </div>
        </app-card>

        @if (outcomes().length) {
          <app-card [title]="'Result (' + successCount() + ' of ' + outcomes().length + ' received)'">
            <div class="ol">
              @for (o of outcomes(); track o.reference) {
                <div class="ol__row" [class.ol__row--fail]="!o.success">
                  <mat-icon>{{ o.success ? 'check_circle' : 'error' }}</mat-icon>
                  <span>{{ o.reference }}</span>
                  @if (o.message) { <span class="text-caption">— {{ o.message }}</span> }
                </div>
              }
            </div>
            @if (atHub() && successCount() > 0) {
              <div class="next">
                <span class="text-caption">Received at your hub — what next?</span>
                <div class="next__btns">
                  <app-button icon="add_box" (pressed)="goLoadingSheet()">Create Manifest Creation</app-button>
                  <app-button variant="stroked" icon="directions_run" (pressed)="goDrs()">Generate DRS</app-button>
                </div>
              </div>
            }
          </app-card>
        }

        <div class="pm__head">
          <h2 class="text-h2 section-title">Pending Manifests</h2>
          @if (fromOptions().length > 1) {
            <app-select class="pm__from" [control]="fromBranchControl" [options]="fromOptions()" label="From branch"
                        [allowEmpty]="true" emptyLabel="All branches" placeholder="All branches" />
          }
        </div>
        @if (loadingManifests()) {
          <app-loader [minHeight]="120" caption="Loading…" />
        } @else if (!visibleManifests().length) {
          <app-card><p class="empty">No manifest is pending receipt at your branch.</p></app-card>
        } @else if (!shownManifests().length) {
          <app-card><p class="empty">No pending manifest matches {{ (filterText() ?? '').trim() || 'this branch' }}.</p></app-card>
        } @else {
          @for (m of pagedManifests(); track m.id) {
            <app-manifest-card [manifest]="m" [branchNames]="branchNames()"
              [showInScanAction]="true" [inScanLoading]="receivingId() === m.id"
              (inScan)="receiveManifest($event)" (pendingLoaded)="onPendingLoaded($event)" />
          }
          @if (pagedManifests().length < shownManifests().length) {
            <!-- Re-created after each page so it fires again if it is still on screen. -->
            @for (k of [shownCount()]; track k) { <div class="pm__end" (appScrollEnd)="showMore()"></div> }
            <div class="pm__more">
              <span class="text-caption">Showing {{ pagedManifests().length }} of {{ shownManifests().length }}</span>
              <app-button variant="stroked" icon="expand_more" (pressed)="showMore()">Show more</app-button>
            </div>
          }
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; }
    .section-title { margin:8px 0 0; }
    .pm__head { display:flex; justify-content:space-between; align-items:flex-end; gap:12px; flex-wrap:wrap; }
    .pm__from { min-width:260px; }
    .pm__end { height:1px; }
    .pm__more { display:flex; flex-direction:column; align-items:center; gap:8px; padding:8px 0 16px; }
    .next { display:flex; flex-direction:column; gap:10px; margin-top:16px; padding-top:14px; border-top:1px solid var(--surface-border); }
    .next__btns { display:flex; gap:10px; flex-wrap:wrap; }
    .row { display:flex; gap:12px; align-items:flex-end; flex-wrap:wrap; }
    .row app-input { flex:1; min-width:200px; }
    .row--sub { margin-top:12px; }
    .ol { display:flex; flex-direction:column; gap:6px; }
    .ol__row { display:flex; align-items:center; gap:8px; font:400 16px var(--font-sans); color:var(--success-600, #16a34a); }
    .ol__row--fail { color:var(--danger-600, #dc2626); }
    .next { display:flex; flex-direction:column; gap:10px; margin-top:16px; padding-top:14px; border-top:1px solid var(--surface-border); }
    .next__btns { display:flex; gap:10px; flex-wrap:wrap; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .mh { display:flex; justify-content:space-between; align-items:center; gap:12px; }
    .mh strong { display:block; font:600 18px var(--font-sans); }
    .tbl__wrap { overflow-x:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .tbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .tbl th { text-align:left; padding:10px 14px; background:var(--surface-muted); color:var(--content-muted); font:600 14px var(--font-sans); text-transform:uppercase; letter-spacing:.03em; white-space:nowrap; }
    .tbl td { padding:10px 14px; border-top:1px solid var(--surface-border); white-space:nowrap; }
    .tr--pick { cursor:pointer; }
    .tr--pick:hover td { background:var(--surface-muted); }
    .tr--done td { background:var(--brand-50); }
    .pick { display:inline-flex; align-items:center; gap:8px; cursor:pointer; }
    .pick input { width:18px; height:18px; accent-color:var(--brand-600); cursor:pointer; }
    .tbl--right { text-align:right; }
    .df__bar { display:flex; justify-content:flex-end; margin-top:16px; }
  `]
})
export class InScan implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);
  /** MSRTC's In Scan Manifest reuses this screen; the route says which flow's manifests it lists. */
  protected readonly flowType: FlowType = inject(ActivatedRoute).snapshot.data['flowType'] === 'MSRTC' ? 'MSRTC' : 'STANDARD';
  protected readonly isMsrtc = this.flowType === 'MSRTC';
  /** Hub Operations opens this screen as "Manifest Receive"; the route carries the name. */
  private readonly hubHeading: string | null = inject(ActivatedRoute).snapshot.data['heading'] ?? null;
  protected readonly heading = this.isMsrtc ? 'In Scan Manifest' : this.hubHeading ?? 'Manifest In Scan';
  private readonly auth = inject(AuthService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly manifestService = inject(ManifestService);
  private readonly masterData = inject(MasterDataService);
  private readonly shipmentService = inject(ShipmentService);

  protected readonly acting = inject(ActingBranchService);
  /** Own branch, or — for a branch-less admin — the branch/hub picked in "Act as". */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  protected readonly myBranchLabel = computed(() => 'your branch');

  readonly scanning = signal(false);
  readonly outcomes = signal<MovementOutcome[]>([]);
  /** True when the branch being received at is a HUB — a received shipment there is not
   *  final-delivery IN_SCAN, it is READY_FOR_MANIFEST and can go onward on a Manifest Creation or out
   *  for delivery on a DRS straight from the hub. */
  readonly hubIds = signal<Set<string>>(new Set());
  readonly atHub = computed(() => !!this.myBranchId && this.hubIds().has(this.myBranchId));
  readonly successCount = computed(() => this.outcomes().filter((o) => o.success).length);

  readonly pendingManifests = signal<Manifest[]>([]);
  /** A hub's in-scan releases each shipment from its manifest as it is received (it goes on to its next leg),
   *  so a manifest left with no shipments is fully received — not shown as a blank Manifest Finalization/manifest. */
  /** A fully received manifest is COMPLETED and no longer listed; ones received before the backend
   *  did that are still DISPATCHED, and are told apart by their cards reporting no shipment left
   *  to receive. */
  private readonly fullyReceived = signal<Set<string>>(new Set());
  readonly visibleManifests = computed(() => {
    const done = this.fullyReceived();
    return this.pendingManifests().filter((m) => !done.has(m.id) && (!this.atHub() || m.shipmentCount > 0));
  });
  protected onPendingLoaded(e: { manifestId: string; pending: number; numbers: string[] }): void {
    if (e.pending === 0) this.fullyReceived.update((s) => new Set(s).add(e.manifestId));
    this.manifestNumbers.update((m) => new Map(m).set(e.manifestId, e.numbers));
  }
  /** Shipment and AWB numbers on each listed manifest, as each card loads them. */
  private readonly manifestNumbers = signal<Map<string, string[]>>(new Map());
  /** Narrows Pending Manifests to one sending branch. */
  readonly fromBranchControl = new FormControl<string | null>(null);
  private readonly fromBranchId = toSignal(this.fromBranchControl.valueChanges, { initialValue: null });
  protected readonly fromOptions = computed(() => fromBranchOptions(this.visibleManifests(), this.branchNames()));
  readonly loadingManifests = signal(true);
  readonly branchNames = signal<Map<string, string>>(new Map());
  /** Set only while that manifest's shipment list is being fetched for the checklist. */
  readonly receivingId = signal<string | null>(null);

  readonly receivingManifest = signal<Manifest | null>(null);
  readonly receivingManifestShipments = signal<Shipment[]>([]);
  readonly loadingReceivingShipments = signal(false);
  /** Package-by-package In Scan: scanned package numbers per tracking number. */
  readonly scannedPackages = signal<Map<string, Set<number>>>(new Map());
  readonly packageScanControl = new FormControl('');
  protected readonly packageProgress = computed(() => {
    const ships = this.receivingManifestShipments();
    const scanned = this.scannedPackages();
    return {
      total: ships.reduce((n, s) => n + packageCount(s), 0),
      scanned: ships.reduce((n, s) => n + (scanned.get(s.trackingNumber)?.size ?? 0), 0),
      complete: receivedSplit(ships, scanned).complete.length
    };
  });
  /** Shipments still short of packages first, fully scanned ones last. */
  protected readonly receivingRows = computed(() => {
    const scanned = this.scannedPackages();
    const done = (s: Shipment) => (scanned.get(s.trackingNumber)?.size ?? 0) === packageCount(s);
    return [...this.receivingManifestShipments()].sort((a, b) => Number(done(a)) - Number(done(b)));
  });

  readonly scanControl = new FormControl('');
  /** What is typed in the Scan box narrows Pending Manifests as it is typed; Enter still scans it. */
  protected readonly filterText = toSignal(this.scanControl.valueChanges, { initialValue: '' });
  /** Manifests the server says carry the typed shipment/AWB number — finds ones whose cards are not shown yet. */
  private readonly matchedIds = signal<Set<string>>(new Set());
  protected readonly shownManifests = computed(() => filterPendingManifests(this.visibleManifests(), {
    fromBranchId: this.fromBranchId() || null, text: this.filterText() ?? '', numbers: this.manifestNumbers(),
    matchedIds: this.matchedIds()
  }));
  /** Cards shown so far: 20, then 20 more each time the list is scrolled to its end. */
  protected readonly shownCount = signal(PENDING_PAGE_SIZE);
  protected readonly pagedManifests = computed(() => this.shownManifests().slice(0, this.shownCount()));
  protected showMore(): void {
    this.shownCount.update((n) => nextShownCount(n, this.shownManifests().length));
  }
  /** Shared by both scanOne() and confirmReceive() — one remark/photo per receive action,
   *  attached to every shipment that action actually receives. */
  readonly remarkControl = new FormControl('');
  readonly selectedPhoto = signal<File | null>(null);
  readonly uploadingPhoto = signal(false);

  constructor() {
    // A new branch or a new typed number starts the list from its first 20 again.
    effect(() => { this.fromBranchId(); this.filterText(); untracked(() => this.shownCount.set(PENDING_PAGE_SIZE)); });
    this.scanControl.valueChanges.pipe(
      map((v) => (v ?? '').trim()),
      debounceTime(300),
      distinctUntilChanged(),
      switchMap((q) => q.length < 3 ? of(new Set<string>())
        : this.shipmentService.list({ page: 0, size: 20, search: q }).pipe(
          map((p) => new Set(p.content.map((x) => x.manifestId).filter((id): id is string => !!id))),
          catchError(() => of(new Set<string>())))),
      takeUntilDestroyed()
    ).subscribe((ids) => this.matchedIds.set(ids));
    let first = true;
    effect(() => {
      this.acting.effectiveId();
      if (first) { first = false; return; }
      untracked(() => { this.cancelReceive(); this.pendingManifests.set([]); this.loadPendingManifests(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set(this.isMsrtc
      ? [{ label: 'MSRTC' }, { label: 'In Scan Manifest' }]
      : this.hubHeading
        ? [{ label: 'Hub Operations' }, { label: this.hubHeading }]
        : [{ label: 'Operations' }, { label: 'Manifest In Scan' }]);
    this.masterData.branchDirectory().subscribe((list) => {
      this.hubIds.set(new Set(list.filter((b) => b.branchType === 'HUB').map((b) => b.id)));
      this.branchNames.set(new Map(list.map((b) => [b.id, `${branchLabel(b)}`])));
    });
    this.loadPendingManifests();
  }

  protected goLoadingSheet(): void { this.router.navigate(['/hub-operations/load-sheet']); }

  protected goDrs(): void { this.router.navigate(['/movement/out-for-delivery']); }

  loadPendingManifests(): void {
    if (!this.myBranchId) return;
    this.loadingManifests.set(true);
    this.manifestService.list({
      page: 0, size: ALL_ROWS, status: 'DISPATCHED', deliveryBranchId: this.myBranchId, sort: 'dispatchedAt,desc',
      flowType: this.flowType
    }).subscribe({
      next: (p) => { this.pendingManifests.set(p.content); this.shownCount.set(PENDING_PAGE_SIZE); this.loadingManifests.set(false); },
      error: () => { this.pendingManifests.set([]); this.loadingManifests.set(false); }
    });
  }

  scanOne(): void {
    const raw = this.scanControl.value?.trim();
    if (!raw) return;
    this.scanControl.setValue('');
    this.resolve(raw);
  }

  protected onPhotoSelected(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0] ?? null;
    this.selectedPhoto.set(file);
  }

  protected clearPhoto(): void {
    this.selectedPhoto.set(null);
  }

  /** Uploads the selected photo (if any) and resolves to its URL, else resolves to null —
   *  callers pipe this before the actual inScan() POST. */
  private resolvePhotoUrl(): Observable<string | null> {
    const file = this.selectedPhoto();
    if (!file) return of(null);
    this.uploadingPhoto.set(true);
    return this.movementService.uploadInScanPhoto(file).pipe(
      map((r) => { this.uploadingPhoto.set(false); return r.url; })
    );
  }

  private resetRemarkAndPhoto(): void {
    this.remarkControl.setValue('');
    this.selectedPhoto.set(null);
  }

  /** One box, three identifiers: try Manifest No. first, then fall back to Shipment No. /
   *  AWB (Tracking) No. — `ShipmentService.search` already matches either column. */
  private resolve(raw: string): void {
    this.scanning.set(true);
    this.manifestService.list({ page: 0, size: 5, search: raw }).subscribe({
      next: (mp) => {
        const manifest = mp.content.find((m) => m.manifestNumber.toLowerCase() === raw.toLowerCase());
        if (manifest) { this.scanning.set(false); this.receiveManifest(manifest); return; }
        this.resolveShipment(raw);
      },
      error: () => this.resolveShipment(raw)
    });
  }

  private resolveShipment(raw: string): void {
    this.shipmentService.list({ page: 0, size: 5, search: raw }).subscribe({
      next: (sp) => {
        // A label's package id resolves to its shipment; scan the AWB, not the suffix.
        const shipment = findByScan(sp.content, raw);
        this.runScan([shipment?.trackingNumber ?? raw]);
      },
      error: () => this.runScan([raw])
    });
  }

  /** Opens the checklist — does not receive anything on its own. */
  receiveManifest(m: Manifest): void {
    if (!this.myBranchId || this.receivingId()) return;
    this.receivingId.set(m.id);
    this.manifestService.shipments(m.id).subscribe({
      next: (shipments) => {
        const pending = shipments.filter((s) => s.status === 'DISPATCHED');
        this.receivingManifestShipments.set(pending);
        this.scannedPackages.set(new Map());
        this.receivingManifest.set(m);
        this.receivingId.set(null);
      },
      error: (err: unknown) => { this.receivingId.set(null); this.notify.error(withReason('Could not load manifest shipments.', err)); }
    });
  }

  protected countOf(s: Shipment): number { return packageCount(s); }
  protected scannedOf(s: Shipment): number { return this.scannedPackages().get(s.trackingNumber)?.size ?? 0; }

  /** Every shipment on the manifest has all its packages ticked or scanned. */
  protected readonly allReceived = computed(() => {
    const ships = this.receivingManifestShipments();
    return ships.length > 0 && receivedSplit(ships, this.scannedPackages()).short.length === 0;
  });

  /** Click instead of scanning: ticks all of a shipment's packages, or clears them when all are ticked.
   *  A pickup manifest is received by scanning only. */
  protected toggleShipment(s: Shipment): void {
    if (this.receivingManifest()?.pickupToHub) return;
    const full = this.scannedOf(s) === this.countOf(s);
    this.scannedPackages.set(markShipmentReceived(this.scannedPackages(), s, !full));
  }

  /** Ticks every shipment on the manifest, or clears them all when every one is already ticked. */
  protected toggleAll(): void {
    if (this.receivingManifest()?.pickupToHub) return;
    const on = !this.allReceived();
    this.scannedPackages.set(this.receivingManifestShipments()
      .reduce((m, s) => markShipmentReceived(m, s, on), new Map(this.scannedPackages())));
  }

  protected onPackageScan(): void {
    const raw = (this.packageScanControl.value ?? '').trim();
    if (!raw) return;
    this.packageScanControl.setValue('');
    const r = recordPackageScan(this.receivingManifestShipments(), this.scannedPackages(), raw);
    switch (r.outcome) {
      case 'added': this.scannedPackages.set(r.scanned); break;
      case 'duplicate': this.notify.error(`${raw} is already scanned.`); break;
      case 'not-on-manifest': this.notify.error(`${raw} is not on this manifest.`); break;
      case 'out-of-range': this.notify.error(`${raw}: shipment ${this.shipmentNoOf(r.trackingNumber)} has only ${this.countOfTracking(r.trackingNumber)} package(s).`); break;
      case 'scan-package-label': this.notify.error(`${raw} has several packages — scan each package sticker.`); break;
    }
  }

  private shipmentNoOf(trackingNumber?: string): string {
    return this.receivingManifestShipments().find((x) => x.trackingNumber === trackingNumber)?.shipmentNumber ?? '';
  }

  private countOfTracking(trackingNumber?: string): number {
    const s = this.receivingManifestShipments().find((x) => x.trackingNumber === trackingNumber);
    return s ? packageCount(s) : 0;
  }

  protected cancelReceive(): void {
    this.receivingManifest.set(null);
    this.receivingManifestShipments.set([]);
    this.scannedPackages.set(new Map());
    this.packageScanControl.setValue('');
  }

  /** Sends every pending shipment and the scanned package labels; the server receives the
   *  fully scanned ones and raises a shortage ticket for the rest. */
  protected confirmReceive(): void {
    const ships = this.receivingManifestShipments();
    const trackingNumbers = ships.map((s) => s.trackingNumber);
    if (!this.myBranchId || !trackingNumbers.length) return;
    const scannedPackages = scannedLabels(this.scannedPackages());
    const short = receivedSplit(ships, this.scannedPackages()).short;
    const missingTrackingNumbers: string[] = [];
    const manifestNumber = this.receivingManifest()?.manifestNumber ?? null;
    const remarks = this.remarkControl.value?.trim() || null;
    this.scanning.set(true);
    this.resolvePhotoUrl().pipe(
      switchMap((photoUrl) => this.movementService.inScan({
        receivingBranchId: this.myBranchId!, trackingNumbers, manifestNumber, missingTrackingNumbers, remarks, photoUrl,
        scannedPackages
      }))
    ).subscribe({
      next: (r) => {
        this.scanning.set(false);
        this.outcomes.set(r.results);
        if (r.failureCount) this.notify.error(`${r.failureCount} of ${r.results.length} failed to receive.`);
        else this.notify.success(`${r.successCount} shipment(s) received.`);
        if (r.shortageTicketNumber) {
          this.notify.error(`${short.length} shipment(s) short of packages, not received — ticket ${r.shortageTicketNumber} raised for the company.`);
        }
        this.resetRemarkAndPhoto();
        this.cancelReceive();
        if (r.successCount) this.loadPendingManifests();
      },
      error: (e: HttpErrorResponse) => {
        this.scanning.set(false); this.uploadingPhoto.set(false);
        this.notify.error(e.error?.message ?? 'Scan failed.');
      }
    });
  }

  private runScan(trackingNumbers: string[]): void {
    if (!this.myBranchId) return;
    const remarks = this.remarkControl.value?.trim() || null;
    this.scanning.set(true);
    this.resolvePhotoUrl().pipe(
      switchMap((photoUrl) => this.movementService.inScan({
        receivingBranchId: this.myBranchId!, trackingNumbers, remarks, photoUrl
      }))
    ).subscribe({
      next: (r) => {
        this.scanning.set(false);
        this.outcomes.set(r.results);
        if (r.failureCount) this.notify.error(`${r.failureCount} of ${r.results.length} failed to receive.`);
        else this.notify.success(`${r.successCount} shipment(s) received.`);
        this.resetRemarkAndPhoto();
        if (r.successCount) this.loadPendingManifests();
      },
      error: (e: HttpErrorResponse) => {
        this.scanning.set(false); this.uploadingPhoto.set(false);
        this.notify.error(e.error?.message ?? 'Scan failed.');
      }
    });
  }
}
