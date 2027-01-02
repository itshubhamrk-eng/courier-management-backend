import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { FormBuilder, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { DistrictFreightLevel, DistrictFreightStatus, WEIGHT_SLABS } from '@core/models/district-level-freight.model';
import { D2dFreight, SaveDistrictToDistrictFreightRequest } from '@core/models/district-to-district-freight.model';
import { formProblems } from '@shared/utils/error-reason.util';
import { NotificationService } from '@core/services/notification.service';

/**
 * Create/edit editor for a District to District Freight rate, following DistrictFreightForm.
 * The From State and (at District level) To State pickers only narrow the District options —
 * there are too many districts to list unscoped — so the page loads options on
 * `fromStateChanged` / `toStateChanged`. At State level the To State is the destination itself.
 * `initialFromStateId` / `initialToStateId` re-open an edited row scoped to its real states.
 */
@Component({
  selector: 'app-d2d-freight-form',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, UiCard, UiSelect, UiButton, MatCheckboxModule],
  template: `
    <form [formGroup]="form" (ngSubmit)="submit()" class="dform">
      <app-card title="Route" subtitle="The district the freight starts from, and the district or state it goes to.">
        <div class="grid">
          <app-select [control]="c('fromStateId')" label="From State" [options]="stateOptions()" placeholder="Select a state" />
          <app-select [control]="c('fromDistrictId')" label="From District" [options]="fromDistrictOptions()"
                      placeholder="Select a state first" />
          <app-select [control]="c('level')" label="Rate Level" [options]="levelOptions" />
          @if (isStateLevel()) {
            <app-select [control]="c('toStateId')" label="To State" [options]="stateOptions()"
                        placeholder="Select a state — applies when a district has no rate of its own" />
          } @else {
            <app-select [control]="c('toStateId')" label="To State" [options]="stateOptions()" placeholder="Select a state" />
            <app-select [control]="c('toDistrictId')" label="To District" [options]="toDistrictOptions()"
                        placeholder="Select a state first" />
          }
        </div>
      </app-card>

      <app-card title="Weight Slab Rates" subtitle="Per-KG rate for each slab. The COMPLETE weight uses exactly one slab's rate — never a progressive split across slabs.">
        <div class="grid3">
          @for (slab of slabs; track slab.key) {
            <label class="fld"><span class="fld__l">{{ slab.label }}<i>*</i></span>
              <input class="fld__i" type="number" step="0.01" min="0" [formControl]="c(slab.key)" /></label>
          }
        </div>
      </app-card>

      <app-card title="ODA (Out of Delivery Area) and Status" subtitle="An inactive rate is not used for pricing.">
        <div class="grid">
          <mat-checkbox [formControl]="c('odaApplicable')">ODA applicable</mat-checkbox>
          <label class="fld"><span class="fld__l">ODA Charge</span>
            <input class="fld__i" type="number" step="0.01" min="0" [formControl]="c('odaCharge')" /></label>
          <app-select [control]="c('status')" label="Status" [options]="statusOptions" />
        </div>
      </app-card>

      <div class="dform__bar">
        <span class="dform__note">@if (form.invalid && form.touched) { Fix the highlighted fields before saving. }</span>
        <div class="dform__actions">
          <app-button variant="stroked" (pressed)="cancelled.emit()">Cancel</app-button>
          <app-button type="submit" icon="save" [loading]="saving()" [disabled]="!isCreate() && form.pristine">
            {{ isCreate() ? 'Create Rate' : 'Save Changes' }}
          </app-button>
        </div>
      </div>
    </form>
  `,
  styles: [`
    .dform { display:flex; flex-direction:column; gap:16px; }
    .grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px 20px; align-items:center; }
    .grid3 { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:16px 20px; }
    .fld { display:flex; flex-direction:column; gap:6px; }
    .fld__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .fld__l i { color:var(--danger); margin-left:2px; font-style:normal; }
    .fld__i { height:42px; padding:0 12px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 17px var(--font-sans); color:var(--content-fg); }
    .fld__i:focus { outline:0; border-color:var(--brand-500); box-shadow:0 0 0 3px var(--brand-100); }
    .dform__bar { position:sticky; bottom:0; display:flex; align-items:center; justify-content:space-between;
      gap:16px; padding:14px 16px; background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .dform__note { font:500 16px var(--font-sans); color:var(--danger); }
    .dform__actions { display:flex; gap:10px; }
    @media (max-width:760px){ .grid, .grid3 { grid-template-columns:1fr; } }
  `]
})
export class D2dFreightForm {
  private readonly notify = inject(NotificationService);
  private readonly fb = inject(FormBuilder);

  readonly mode = input<'create' | 'edit'>('create');
  readonly row = input<D2dFreight | null>(null);
  readonly saving = input(false);
  readonly stateOptions = input<SelectOption[]>([]);
  readonly fromDistrictOptions = input<SelectOption[]>([]);
  readonly toDistrictOptions = input<SelectOption[]>([]);
  readonly initialFromStateId = input<string | null>(null);
  readonly initialToStateId = input<string | null>(null);

  readonly saved = output<SaveDistrictToDistrictFreightRequest>();
  readonly cancelled = output<void>();
  readonly fromStateChanged = output<string | null>();
  readonly toStateChanged = output<string | null>();

  protected readonly slabs = WEIGHT_SLABS;
  protected readonly levelOptions: SelectOption[] = [
    { value: 'DISTRICT', label: 'District' },
    { value: 'STATE', label: 'State (fallback when no district rate)' }
  ];
  protected readonly statusOptions: SelectOption[] = [{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }];
  private readonly level = signal<DistrictFreightLevel>('DISTRICT');
  protected readonly isStateLevel = computed(() => this.level() === 'STATE');
  protected readonly isCreate = computed(() => this.mode() === 'create');
  private readonly hydrated = signal(false);

  protected readonly form: FormGroup = this.build();

  constructor() {
    effect(() => { const r = this.row(); if (r && this.mode() === 'edit') this.hydrate(r); });
    // A district picked under the old state is no longer among the options.
    this.c('fromStateId').valueChanges.subscribe((v: string | null) => {
      this.c('fromDistrictId').setValue(null);
      this.fromStateChanged.emit(v);
    });
    this.c('toStateId').valueChanges.subscribe((v: string | null) => {
      this.c('toDistrictId').setValue(null);
      this.toStateChanged.emit(v);
    });
    this.c('level').valueChanges.subscribe((v: DistrictFreightLevel) => {
      this.applyLevel(v);
      // An edited State-level row has its To State set without the page having loaded its
      // districts. Not in applyLevel: hydrate() calls that with the options already loaded.
      const toStateId: string | null = this.c('toStateId').value;
      if (v === 'DISTRICT' && toStateId) this.toStateChanged.emit(toStateId);
    });
  }

  /** To District is required only at District level; To State only at State level. */
  private applyLevel(level: DistrictFreightLevel): void {
    this.level.set(level);
    const district = this.c('toDistrictId');
    const state = this.c('toStateId');
    if (level === 'STATE') {
      district.clearValidators(); district.setValue(null, { emitEvent: false });
      state.setValidators(Validators.required);
    } else {
      district.setValidators(Validators.required);
      state.clearValidators();
    }
    district.updateValueAndValidity({ emitEvent: false });
    state.updateValueAndValidity({ emitEvent: false });
  }

  protected c(name: string): FormControl { return this.form.get(name) as FormControl; }

  private hydrate(row: D2dFreight): void {
    if (this.hydrated()) return;
    // emitEvent:false — the page has already loaded the district options for these states.
    this.form.patchValue({
      fromStateId: this.initialFromStateId(), fromDistrictId: row.fromDistrictId,
      level: row.level,
      toStateId: row.level === 'STATE' ? row.toStateId : this.initialToStateId(),
      toDistrictId: row.toDistrictId,
      rate1To15: row.rate1To15, rate16To50: row.rate16To50, rate51To100: row.rate51To100,
      rate101To1000: row.rate101To1000, rate1001To1500: row.rate1001To1500, rate1501To2000: row.rate1501To2000,
      odaApplicable: row.odaApplicable, odaCharge: row.odaCharge, status: row.status
    }, { emitEvent: false });
    this.applyLevel(row.level);
    this.form.markAsPristine();
    this.hydrated.set(true);
  }

  private build(): FormGroup {
    const rate = () => [null as number | null, [Validators.required, Validators.min(0)]];
    return this.fb.group({
      fromStateId: [null as string | null],
      fromDistrictId: [null as string | null, Validators.required],
      level: ['DISTRICT' as DistrictFreightLevel],
      toStateId: [null as string | null],
      toDistrictId: [null as string | null, Validators.required],
      rate1To15: rate(), rate16To50: rate(), rate51To100: rate(),
      rate101To1000: rate(), rate1001To1500: rate(), rate1501To2000: rate(),
      odaApplicable: [true],
      odaCharge: [250, [Validators.required, Validators.min(0)]],
      status: ['ACTIVE' as DistrictFreightStatus]
    });
  }

  protected submit(): void {
    if (this.form.invalid) { this.form.markAllAsTouched(); this.notify.error(formProblems(this.form)); return; }

    const v = this.form.getRawValue();
    const stateLevel = v.level === 'STATE';
    const body: SaveDistrictToDistrictFreightRequest = {
      fromDistrictId: v.fromDistrictId,
      toDistrictId: stateLevel ? null : v.toDistrictId,
      toStateId: stateLevel ? v.toStateId : null,
      rate1To15: Number(v.rate1To15), rate16To50: Number(v.rate16To50), rate51To100: Number(v.rate51To100),
      rate101To1000: Number(v.rate101To1000), rate1001To1500: Number(v.rate1001To1500), rate1501To2000: Number(v.rate1501To2000),
      odaApplicable: !!v.odaApplicable, odaCharge: Number(v.odaCharge),
      status: v.status
    };
    this.saved.emit(this.isCreate() ? body : { ...body, version: this.row()!.version });
  }
}
