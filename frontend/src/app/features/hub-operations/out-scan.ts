import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { Subscription, of } from 'rxjs';
import { catchError, debounceTime, distinctUntilChanged, map, switchMap } from 'rxjs/operators';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { Manifest, MovementOutcome } from '@core/models/shipment.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { HubOperationsService } from './hub-operations.service';
import { ALL_ROWS } from '@core/models/page.model';
import { ShipmentService } from '@features/shipment/shipment.service';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { ScrollEndDirective } from '@shared/directives/scroll-end.directive';
import { branchLabel } from '@shared/utils/branch-label.util';
import { PENDING_PAGE_SIZE, nextShownCount } from '@features/shipment-movement/pending-manifest-filter.util';

/**
 * Out Scan — before a hub-originated Manifest Creation may dispatch, every shipment on it must
 * be confirmed physically present. Picking a Manifest Creation lists its `MANIFEST_CREATED`
 * shipments (unscanned first); scanning an AWB (or typing it) confirms one at a time. A
 * shipment already out-scanned, not on this Manifest Creation, or not physically here is
 * rejected — see `HubOperationsService.outScan`. Dispatch itself happens on the
 * Dispatch screen (Manifest Finalization), reused as-is.
 */
@Component({
  selector: 'app-hub-out-scan',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, ActAsBranch, UiCard, UiButton, UiInput, UiLoader, UiSelect, ScrollEndDirective],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Out Scan</h1><p class="text-caption">Confirm shipments physically present before dispatch.</p></div>
        <div class="head-actions">
          <app-act-as-branch />
          <app-button variant="stroked" icon="refresh" (pressed)="loadOpenManifests()">Refresh</app-button>
        </div>
      </header>

      @if (!myBranchId) {
        <app-card><p class="empty">{{ acting.canAct() ? 'Pick a branch or hub above.' : 'No hub assigned — ask an admin.' }}</p></app-card>
      } @else if (!activeManifest()) {
        <app-card title="Manifest Creations ready for Out Scan">
          @if (loadingManifests()) {
            <app-loader [minHeight]="100" caption="Loading…" />
          } @else if (!openManifests().length) {
            <p class="empty">No Manifest Creation from this hub is awaiting out-scan.</p>
          } @else {
            <div class="bar">
              <app-input class="bar__q" [control]="searchControl" label="Search" placeholder="Manifest, shipment no. or destination" />
              @if (toOptions().length > 1) {
                <app-select class="bar__to" [control]="toBranchControl" [options]="toOptions()" label="To branch"
                            [allowEmpty]="true" emptyLabel="All branches" placeholder="All branches" />
              }
            </div>
            @if (!visible().length) {
              <p class="empty">No manifest matches.</p>
            } @else {
              <div class="ml">
                @for (m of paged(); track m.id) {
                  <div class="mrow">
                    <div><strong>{{ m.manifestNumber }}</strong>
                      <span class="text-caption">→ {{ branchName(m.deliveryBranchId) }} · {{ m.shipmentCount }} shipment(s) · {{ m.totalWeight }} kg</span></div>
                    <app-button (pressed)="selectManifest(m)">Out Scan</app-button>
                  </div>
                }
              </div>
              @if (paged().length < visible().length) {
                <!-- Re-created after each page so it fires again if it is still on screen. -->
                @for (k of [shownCount()]; track k) { <div class="end" (appScrollEnd)="showMore()"></div> }
                <div class="more">
                  <span class="text-caption">Showing {{ paged().length }} of {{ visible().length }}</span>
                  <app-button variant="stroked" icon="expand_more" (pressed)="showMore()">Show more</app-button>
                </div>
              }
            }
          }
        </app-card>
      } @else {
        <app-card>
          <div class="mh">
            <div><strong>{{ activeManifest()!.manifestNumber }}</strong>
              <span class="text-caption">{{ scannedCount() }} scanned</span></div>
            <app-button variant="stroked" icon="close" (pressed)="activeManifest.set(null)">Done</app-button>
          </div>
        </app-card>

        <app-card title="Scan">
          <div class="row" (keydown.enter)="scanOne()">
            <app-input [control]="scanControl" label="Shipment No." placeholder="Scan or type…" />
            <app-button icon="qr_code_scanner" [loading]="scanning()" (pressed)="scanOne()">Scan</app-button>
          </div>
        </app-card>

        @if (outcomes().length) {
          <app-card title="Scan Log">
            <div class="ol">
              @for (o of outcomes(); track o.reference) {
                <div class="ol__row" [class.ol__row--fail]="!o.success">
                  <span>{{ o.success ? '✓' : '✗' }}</span> {{ o.reference }} — {{ o.message || (o.success ? 'Out-scanned' : 'Failed') }}
                </div>
              }
            </div>
          </app-card>
        }
      }
    </div>
  `,
  styles: [`
    .page__head { display:flex; justify-content:space-between; align-items:flex-start; gap:12px; flex-wrap:wrap; }
    .head-actions { display:flex; align-items:flex-end; gap:8px; flex-wrap:wrap; }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:20px; }
    .ml { display:flex; flex-direction:column; gap:8px; }
    .bar { display:flex; gap:12px; align-items:flex-end; flex-wrap:wrap; margin-bottom:8px; }
    .bar__q { flex:1; min-width:220px; }
    .bar__to { min-width:240px; }
    .end { height:1px; }
    .more { display:flex; flex-direction:column; align-items:center; gap:8px; padding:12px 0 4px; }
    .mrow { display:flex; justify-content:space-between; align-items:center; padding:10px 0; border-top:1px solid var(--surface-border); }
    .mrow:first-child { border-top:none; }
    .mh { display:flex; justify-content:space-between; align-items:center; gap:12px; }
    .mh strong { display:block; font:600 18px var(--font-sans); }
    .row { display:flex; gap:12px; align-items:flex-end; flex-wrap:wrap; }
    .row app-input { flex:1; min-width:200px; }
    .ol { display:flex; flex-direction:column; gap:6px; }
    .ol__row { display:flex; align-items:center; gap:8px; font:400 16px var(--font-sans); color:var(--success-600, #16a34a); }
    .ol__row--fail { color:var(--danger-600, #dc2626); }
  `]
})
export class HubOutScan implements OnInit {
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  protected readonly acting = inject(ActingBranchService);
  private readonly manifestService = inject(ManifestService);
  private readonly hubOperationsService = inject(HubOperationsService);
  private readonly masterData = inject(MasterDataService);
  private readonly shipmentService = inject(ShipmentService);

  /** The user's own branch, or the one a user without a branch picked to act as. */
  protected get myBranchId(): string | null { return this.acting.effectiveId(); }
  private loadSub?: Subscription;
  readonly loadingManifests = signal(true);
  readonly openManifests = signal<Manifest[]>([]);
  readonly activeManifest = signal<Manifest | null>(null);
  readonly scanning = signal(false);
  readonly outcomes = signal<MovementOutcome[]>([]);
  readonly scannedCount = computed(() => this.outcomes().filter((o) => o.success).length);

  readonly scanControl = new FormControl('');

  private readonly branchNames = signal<Map<string, string>>(new Map());
  protected branchName(id: string | null | undefined): string { return (id && this.branchNames().get(id)) || '—'; }
  /** Narrows the list to manifests going to one branch. */
  readonly toBranchControl = new FormControl<string | null>(null);
  private readonly toBranchId = toSignal(this.toBranchControl.valueChanges, { initialValue: null });
  /** Matches a manifest number or destination as typed; a shipment/AWB number is looked up on the server. */
  readonly searchControl = new FormControl('');
  private readonly searchText = toSignal(this.searchControl.valueChanges, { initialValue: '' });
  /** Manifests the server says carry the typed shipment/AWB number. */
  private readonly matchedIds = signal<Set<string>>(new Set());
  /** One option per destination of a listed manifest, in list order. */
  readonly toOptions = computed((): SelectOption[] => {
    const seen = new Set<string>();
    return this.openManifests().map((m) => m.deliveryBranchId)
      .filter((id): id is string => !!id && !seen.has(id) && !!seen.add(id))
      .map((id) => ({ value: id, label: this.branchName(id) }));
  });
  readonly visible = computed(() => {
    const q = (this.searchText() ?? '').trim().toLowerCase();
    const to = this.toBranchId();
    const hits = this.matchedIds();
    return this.openManifests().filter((m) => (!to || m.deliveryBranchId === to)
      && (!q || m.manifestNumber.toLowerCase().includes(q)
        || this.branchName(m.deliveryBranchId).toLowerCase().includes(q) || hits.has(m.id)));
  });
  /** Rows shown so far: 20, then 20 more each time the list is scrolled to its end. */
  readonly shownCount = signal(PENDING_PAGE_SIZE);
  readonly paged = computed(() => this.visible().slice(0, this.shownCount()));
  showMore(): void { this.shownCount.update((n) => nextShownCount(n, this.visible().length)); }

  constructor() {
    // A new branch or a new search starts the list from its first 20 again.
    effect(() => { this.toBranchId(); this.searchText(); untracked(() => this.shownCount.set(PENDING_PAGE_SIZE)); });
    this.searchControl.valueChanges.pipe(
      map((v) => (v ?? '').trim()),
      debounceTime(300),
      distinctUntilChanged(),
      switchMap((q) => q.length < 3 ? of(new Set<string>())
        : this.shipmentService.list({ page: 0, size: 20, search: q }).pipe(
          map((p) => new Set(p.content.map((x) => x.manifestId).filter((id): id is string => !!id))),
          catchError(() => of(new Set<string>())))),
      takeUntilDestroyed()
    ).subscribe((ids) => this.matchedIds.set(ids));
    effect(() => {
      this.acting.effectiveId();
      // A manifest opened for the previous hub must not be scanned as the new one.
      untracked(() => { this.activeManifest.set(null); this.outcomes.set([]); this.loadOpenManifests(); });
    });
  }

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Hub Operations' }, { label: 'Out Scan' }]);
    this.masterData.branchDirectory().subscribe((list) =>
      this.branchNames.set(new Map(list.map((b) => [b.id, branchLabel({ ...b, branchUserName: null })]))));
  }

  loadOpenManifests(): void {
    this.loadSub?.unsubscribe();
    if (!this.myBranchId) return;
    this.loadingManifests.set(true);
    this.loadSub = this.manifestService.list({
      page: 0, size: ALL_ROWS, status: 'CREATED', bookingBranchId: this.myBranchId, sort: 'createdAt,desc',
      flowType: 'STANDARD'
    }).subscribe({
      next: (p) => { this.openManifests.set(p.content); this.shownCount.set(PENDING_PAGE_SIZE); this.loadingManifests.set(false); },
      error: () => { this.openManifests.set([]); this.loadingManifests.set(false); }
    });
  }

  selectManifest(m: Manifest): void {
    this.activeManifest.set(m);
    this.outcomes.set([]);
  }

  scanOne(): void {
    const raw = this.scanControl.value?.trim();
    const manifest = this.activeManifest();
    if (!raw || !manifest || !this.myBranchId) return;
    this.scanControl.setValue('');
    this.scanning.set(true);
    this.hubOperationsService.outScan({
      manifestId: manifest.id, hubBranchId: this.myBranchId, trackingNumbers: [raw]
    }).subscribe({
      next: (outcomes) => {
        this.scanning.set(false);
        this.outcomes.update((prev) => [...outcomes, ...prev]);
        const o = outcomes[0];
        if (o && !o.success) this.notify.error(o.message || 'Scan failed.');
      },
      error: (e) => { this.scanning.set(false); this.notify.error(e.error?.message ?? 'Scan failed.'); }
    });
  }
}
