import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router } from '@angular/router';
import { Observable, forkJoin, of } from 'rxjs';
import { catchError, map, switchMap } from 'rxjs/operators';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { D2dFreight, SaveDistrictToDistrictFreightRequest } from '@core/models/district-to-district-freight.model';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { MasterDataService } from '@features/masters/master-data.service';
import { D2dFreightForm } from './components/d2d-freight-form';
import { D2dFreightService } from './d2d-freight.service';
import { withReason } from '@shared/utils/error-reason.util';

interface Scope { stateId: string | null; options: SelectOption[]; }

/** Edit — loads the row, PUTs a full replacement with its version, reloads on a stale 409. */
@Component({
  selector: 'app-d2d-freight-edit',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiCard, UiLoader, D2dFreightForm],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Edit District to District Freight Rate</h1><p class="text-caption">Change the route, rates, ODA or status.</p></div>
      </header>
      @if (loading()) {
        <app-loader [minHeight]="280" caption="Loading…" />
      } @else if (!row()) {
        <app-card><p class="empty">Rate not found or outside your scope.</p></app-card>
      } @else {
        <app-d2d-freight-form mode="edit" [row]="row()" [saving]="saving()" [stateOptions]="stateOptions()"
          [fromDistrictOptions]="fromDistrictOptions()" [toDistrictOptions]="toDistrictOptions()"
          [initialFromStateId]="initialFromStateId()" [initialToStateId]="initialToStateId()"
          (fromStateChanged)="onFromStateChanged($event)" (toStateChanged)="onToStateChanged($event)"
          (saved)="save($event)" (cancelled)="cancel()" />
      }
    </div>
  `,
  styles: [`.empty{ font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:24px; }`]
})
export class D2dFreightEdit implements OnInit {
  private readonly service = inject(D2dFreightService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly row = signal<D2dFreight | null>(null);
  readonly stateOptions = signal<SelectOption[]>([]);
  readonly fromDistrictOptions = signal<SelectOption[]>([]);
  readonly toDistrictOptions = signal<SelectOption[]>([]);
  readonly initialFromStateId = signal<string | null>(null);
  readonly initialToStateId = signal<string | null>(null);
  private id = '';

  ngOnInit(): void {
    this.id = this.route.snapshot.paramMap.get('id') ?? '';
    this.masters.options('states').subscribe((o) => this.stateOptions.set(o));
    this.load();
  }

  onFromStateChanged(stateId: string | null): void { this.loadDistricts(stateId, this.fromDistrictOptions); }
  onToStateChanged(stateId: string | null): void { this.loadDistricts(stateId, this.toDistrictOptions); }

  private loadDistricts(stateId: string | null, target: { set: (o: SelectOption[]) => void }): void {
    target.set([]);
    if (stateId) this.masters.masterOptionsScoped('districts', { stateId }).subscribe((o) => target.set(o));
  }

  /** The row carries only district ids, so each district's own record supplies the state
   *  that scopes its picker, loaded before the form shows. */
  private scope(districtId: string | null): Observable<Scope> {
    const none: Scope = { stateId: null, options: [] };
    if (!districtId) return of(none);
    return this.masters.get(MASTER_DEFINITIONS.districts, districtId).pipe(
      switchMap((district) => {
        const stateId = (district['stateId'] as string | null) ?? null;
        if (!stateId) return of(none);
        return this.masters.masterOptionsScoped('districts', { stateId }).pipe(map((options) => ({ stateId, options })));
      }),
      catchError(() => of(none))
    );
  }

  private load(): void {
    this.loading.set(true);
    this.service.get(this.id).pipe(
      switchMap((r) => forkJoin({ r: of(r), from: this.scope(r.fromDistrictId), to: this.scope(r.toDistrictId) }))
    ).subscribe({
      next: ({ r, from, to }) => {
        this.breadcrumb.set([
          { label: 'District to District Freight', route: '/district-to-district-freight' },
          { label: `${r.fromDistrictName ?? '—'} → ${r.level === 'STATE' ? (r.toStateName ?? '—') : (r.toDistrictName ?? '—')}` },
          { label: 'Edit' }
        ]);
        this.initialFromStateId.set(from.stateId);
        this.fromDistrictOptions.set(from.options);
        this.initialToStateId.set(to.stateId);
        this.toDistrictOptions.set(to.options);
        this.row.set(r);
        this.loading.set(false);
      },
      error: () => { this.row.set(null); this.loading.set(false); }
    });
  }

  save(body: SaveDistrictToDistrictFreightRequest): void {
    this.saving.set(true);
    this.service.update(this.id, body).subscribe({
      next: () => { this.saving.set(false); this.notify.success('Rate updated.'); this.cancel(); },
      error: (err: HttpErrorResponse) => {
        this.saving.set(false);
        // A 409 is either a pair that already exists (keep what was typed) or a stale version.
        if (err.status === 409 && err.error?.errorCode === 'DUPLICATE_RESOURCE') this.notify.error(err.error.message);
        else if (err.status === 409 && err.error?.errorCode === 'DUPLICATE_RESOURCE') this.notify.error(err.error.message);
 else if (err.status === 409) { this.notify.error('This rate changed since you opened it. Reloading the latest version.'); this.load(); }
        else if (err.status === 400 || err.status === 422) this.notify.error(err.error?.message ?? 'Please correct the highlighted fields.');
        else this.notify.error(withReason('Could not update the rate.', err));
      }
    });
  }

  cancel(): void { this.router.navigate(['/district-to-district-freight']); }
}
