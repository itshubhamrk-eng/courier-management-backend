import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { SaveDistrictToDistrictFreightRequest } from '@core/models/district-to-district-freight.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { MasterDataService } from '@features/masters/master-data.service';
import { D2dFreightForm } from './components/d2d-freight-form';
import { D2dFreightService } from './d2d-freight.service';
import { withReason } from '@shared/utils/error-reason.util';

/** Create — wraps D2dFreightForm in create mode and posts. */
@Component({
  selector: 'app-d2d-freight-create',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [D2dFreightForm],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">New District to District Freight Rate</h1><p class="text-caption">Set the six weight-slab rates and ODA for one From District + destination.</p></div>
      </header>
      <app-d2d-freight-form mode="create" [saving]="saving()" [stateOptions]="stateOptions()"
        [fromDistrictOptions]="fromDistrictOptions()" [toDistrictOptions]="toDistrictOptions()"
        (fromStateChanged)="onFromStateChanged($event)" (toStateChanged)="onToStateChanged($event)"
        (saved)="save($event)" (cancelled)="cancel()" />
    </div>
  `
})
export class D2dFreightCreate {
  private readonly service = inject(D2dFreightService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly router = inject(Router);

  readonly saving = signal(false);
  readonly stateOptions = signal<SelectOption[]>([]);
  readonly fromDistrictOptions = signal<SelectOption[]>([]);
  readonly toDistrictOptions = signal<SelectOption[]>([]);

  constructor() {
    this.breadcrumb.set([{ label: 'District to District Freight', route: '/district-to-district-freight' }, { label: 'New' }]);
    this.masters.options('states').subscribe((o) => this.stateOptions.set(o));
  }

  onFromStateChanged(stateId: string | null): void { this.loadDistricts(stateId, this.fromDistrictOptions); }
  onToStateChanged(stateId: string | null): void { this.loadDistricts(stateId, this.toDistrictOptions); }

  private loadDistricts(stateId: string | null, target: { set: (o: SelectOption[]) => void }): void {
    target.set([]);
    if (stateId) this.masters.masterOptionsScoped('districts', { stateId }).subscribe((o) => target.set(o));
  }

  save(body: SaveDistrictToDistrictFreightRequest): void {
    this.saving.set(true);
    this.service.create(body).subscribe({
      next: () => {
        this.saving.set(false);
        this.notify.success('District to District Freight rate created.');
        this.router.navigate(['/district-to-district-freight']);
      },
      error: (err: HttpErrorResponse) => {
        this.saving.set(false);
        if (err.status === 409) this.notify.error(err.error?.message ?? 'This From + To combination already exists.');
        else if (err.status === 400 || err.status === 422) this.notify.error(err.error?.message ?? 'Please correct the highlighted fields.');
        else this.notify.error(withReason('Could not create the rate.', err));
      }
    });
  }

  cancel(): void { this.router.navigate(['/district-to-district-freight']); }
}
