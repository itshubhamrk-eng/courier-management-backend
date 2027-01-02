import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { DecimalPipe } from '@angular/common';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { Subject, catchError, of, switchMap } from 'rxjs';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';
import { CpBoxRate, CpBoxRateImportResult, SaveCpBoxRateRequest } from '@core/models/cp-box-rate.model';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { UiTable, TableColumn } from '@shared/components/ui-table/ui-table';
import { StatusBadge } from '@shared/components/status-badge/status-badge';
import { MasterDataService } from '@features/masters/master-data.service';
import { BranchService } from '@features/branch/branch.service';
import { CpBoxRateService } from './cp-box-rate.service';
import { formProblems, withReason } from '@shared/utils/error-reason.util';

const DEFAULT_ODA_CHARGE = 250;

/**
 * Box rates of one CP: a rate per box to each destination district, which prices the CP's
 * walk-in bookings when its Rate type is Per Box. Added by hand or uploaded from Excel; the
 * upload is previewed (nothing saved) before it is imported. The CP's own district is the From
 * side, so unlike Customer Box Rates there is no From picker.
 */
@Component({
  selector: 'app-cp-box-rates',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, ReactiveFormsModule, MatCheckboxModule, MatIconModule, MatMenuModule,
    UiButton, UiInput, UiSelect, UiTable, StatusBadge],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">CP Box Rates</h1><p class="text-caption">Rate per box from a CP to each destination district, for a CP priced per box.</p></div>
        <div class="page__actions">
          <app-button variant="stroked" icon="download" (pressed)="downloadTemplate()">Download template</app-button>
          @if (canEdit) {
            <app-button variant="stroked" icon="upload_file" [loading]="previewing()" [disabled]="importing() || !branchId()" (pressed)="fileInput.click()">Upload Excel</app-button>
            <app-button icon="add" [disabled]="!branchId()" (pressed)="add()">Add Rate</app-button>
          }
          <input #fileInput type="file" accept=".xlsx,.xls" hidden (change)="onFile($event)" />
        </div>
      </header>

      <div class="filters">
        <app-select [control]="branchCtl" label="CP" [options]="branchOpts()" placeholder="Select a CP" />
      </div>
      @if (!branchId()) {
        <p class="text-caption hint">Pick the CP first.</p>
      }

      @if (perKg()) {
        <p class="note"><mat-icon>info</mat-icon> This CP is priced per kg. Set Rate type to Per Box on the branch to use these rates.</p>
      }

      @if (formOpen()) {
        <form class="app-card edit" [formGroup]="form" (ngSubmit)="save()">
          <h2 class="text-h3">{{ editing() ? 'Edit rate' : 'New rate' }}</h2>
          <div class="edit__grid">
            <app-select [control]="form.controls.stateId" label="To state" [options]="stateOpts()" placeholder="Select state" />
            <app-select [control]="form.controls.districtId" label="To district" [options]="districtOpts()" placeholder="Select district" />
            <app-input [control]="form.controls.ratePerBox" label="Rate per box" type="number" [min]="0" [step]="0.01" [required]="true" />
            <mat-checkbox [formControl]="form.controls.odaApplicable">ODA applicable</mat-checkbox>
            <app-input [control]="form.controls.odaCharge" label="ODA charge" type="number" [min]="0" [step]="0.01" />
          </div>
          <div class="bar">
            <app-button variant="stroked" (pressed)="closeForm()">Cancel</app-button>
            <app-button icon="save" [loading]="saving()" (pressed)="save()">Save</app-button>
          </div>
        </form>
      }

      @if (preview(); as p) {
        <section class="app-card imp">
          <div class="summary">
            <span class="chip">Rows: {{ p.totalRows }}</span>
            <span class="chip chip--ok">{{ imported() ? 'Districts saved' : 'Districts to save' }}: {{ p.okDistricts }}</span>
            <span class="chip chip--err">Errors: {{ p.failedRows }}</span>
            <span class="chip">{{ imported() ? 'Committed' : 'Preview (nothing saved yet)' }}</span>
          </div>
          <div class="rows app-scroll">
            <table class="rtbl">
              <thead><tr><th>Row</th><th>District</th><th>Pin Code</th><th>Rate per box</th><th>Status</th><th>Message</th></tr></thead>
              <tbody>
                @for (r of p.rows; track r.rowNumber) {
                  <tr [class.err]="r.status === 'ERROR'">
                    <td>{{ r.rowNumber }}</td>
                    <td>{{ r.districtName || '—' }}</td>
                    <td>{{ r.pincode || '—' }}</td>
                    <td>{{ r.ratePerBox === null ? '—' : (r.ratePerBox | number: '1.2-4') }}</td>
                    <td>{{ r.status }}</td>
                    <td>{{ r.message || '—' }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <div class="bar">
            <app-button variant="stroked" [disabled]="importing()" (pressed)="closePreview()">{{ imported() ? 'Done' : 'Cancel' }}</app-button>
            @if (!imported()) {
              <app-button data-test="import" icon="cloud_upload" [disabled]="!hasOkRows()" [loading]="importing()" (pressed)="commit()">Import</app-button>
            }
          </div>
        </section>
      }

      <app-table [columns]="columns" [rows]="rates()" [loading]="loading()"
                 [emptyTitle]="branchId() ? 'No box rates' : 'Select a CP'"
                 [emptyHint]="branchId() ? 'Add a rate or upload an Excel sheet.' : 'Box rates are listed per CP.'">
        <ng-template #row let-r>
          <td>{{ r.districtName || '—' }}</td>
          <td>{{ r.stateName || '—' }}</td>
          <td>{{ r.ratePerBox | number: '1.2-4' }}</td>
          <td>{{ r.odaApplicable ? 'Yes' : 'No' }}</td>
          <td>{{ r.odaApplicable ? (r.odaCharge | number: '1.2-4') : '—' }}</td>
          <td><app-status-badge [value]="r.status" /></td>
          <td class="col-actions">
            @if (canEdit) {
              <button class="kebab" [matMenuTriggerFor]="menu" aria-label="Actions"><mat-icon>more_vert</mat-icon></button>
              <mat-menu #menu="matMenu">
                <button mat-menu-item (click)="edit(r)"><mat-icon>edit</mat-icon><span>Edit</span></button>
                @if (r.status === 'INACTIVE') {
                  <button mat-menu-item (click)="setStatus(r, 'activate')"><mat-icon>check_circle</mat-icon><span>Activate</span></button>
                } @else {
                  <button mat-menu-item (click)="setStatus(r, 'deactivate')"><mat-icon>block</mat-icon><span>Deactivate</span></button>
                }
                <button mat-menu-item (click)="remove(r)"><mat-icon>delete</mat-icon><span>Delete</span></button>
              </mat-menu>
            }
          </td>
        </ng-template>
      </app-table>
    </div>
  `,
  styles: [`
    .filters { display:grid; grid-template-columns:minmax(0,360px); gap:12px; }
    .hint { margin:0; }
    .note { display:flex; align-items:center; gap:8px; margin:0; padding:10px 14px; border-radius:var(--r-field);
      background:var(--surface-muted); border:1px solid var(--surface-border); font:500 16px var(--font-sans); }
    .edit, .imp { padding:16px; display:flex; flex-direction:column; gap:12px; }
    .edit h2 { margin:0; }
    .edit__grid { display:grid; grid-template-columns:repeat(5,minmax(0,1fr)); gap:12px; align-items:end; }
    .edit__grid mat-checkbox { align-self:end; min-height:44px; }
    .bar { display:flex; justify-content:flex-end; gap:10px; }
    .summary { display:flex; gap:8px; flex-wrap:wrap; }
    .chip { display:inline-flex; align-items:center; height:26px; padding:0 10px; border-radius:999px;
      background:var(--surface-muted); font:600 15px var(--font-sans); color:var(--content-fg); }
    .chip--ok { background:var(--success-bg); color:var(--success); }
    .chip--err { background:var(--danger-bg); color:var(--danger); }
    .rows { max-height:320px; overflow:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .rtbl { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .rtbl th { position:sticky; top:0; text-align:left; padding:8px 10px; font:600 15px var(--font-sans); }
    .rtbl td { padding:6px 10px; border-top:1px solid var(--surface-border); word-break:break-word; }
    .rtbl tr.err td { background:var(--danger-bg); color:var(--danger); }
    .col-actions { text-align:right; width:56px; }
    .kebab { border:0; background:transparent; cursor:pointer; color:var(--content-muted); display:inline-flex; padding:4px; border-radius:8px; }
    .kebab:hover { background:var(--surface-muted); }
    @media (max-width:900px){ .filters, .edit__grid { grid-template-columns:1fr; } }
  `]
})
export class CpBoxRates implements OnInit {
  private readonly service = inject(CpBoxRateService);
  private readonly branches = inject(BranchService);
  private readonly masters = inject(MasterDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly dialogService = inject(DialogService);
  private readonly destroyRef = inject(DestroyRef);

  /** Writes are company-admin only on the server (as District Level Freight); there are no
   *  permission codes for this module. */
  protected readonly canEdit = inject(PermissionService).hasRole(AppRole.COMPANY_ADMIN);

  readonly branchCtl = new FormControl<string>('', { nonNullable: true });
  protected readonly branchId = signal('');
  protected readonly branchOpts = signal<SelectOption[]>([]);
  protected readonly perKg = signal(false);
  protected readonly rates = signal<CpBoxRate[]>([]);
  protected readonly loading = signal(false);

  readonly form = new FormGroup({
    stateId: new FormControl<string | null>(null),
    districtId: new FormControl<string | null>(null, Validators.required),
    ratePerBox: new FormControl<number | null>(null, [Validators.required, Validators.min(0.01)]),
    odaApplicable: new FormControl(true, { nonNullable: true }),
    odaCharge: new FormControl<number | null>(DEFAULT_ODA_CHARGE, Validators.min(0))
  });
  protected readonly formOpen = signal(false);
  protected readonly editing = signal<CpBoxRate | null>(null);
  protected readonly saving = signal(false);
  protected readonly stateOpts = signal<SelectOption[]>([]);
  protected readonly districtOpts = signal<SelectOption[]>([]);

  protected readonly preview = signal<CpBoxRateImportResult | null>(null);
  protected readonly imported = signal(false);
  protected readonly previewing = signal(false);
  protected readonly importing = signal(false);
  protected readonly hasOkRows = computed(() => !!this.preview()?.rows.some((r) => r.status === 'OK'));
  /** The file behind the preview on screen: what Import sends. */
  private file: File | null = null;

  private readonly reload$ = new Subject<void>();

  protected readonly columns: TableColumn<CpBoxRate>[] = [
    { key: 'districtName', header: 'To district' },
    { key: 'stateName', header: 'State' },
    { key: 'ratePerBox', header: 'Rate per box' },
    { key: 'odaApplicable', header: 'ODA' },
    { key: 'odaCharge', header: 'ODA charge' },
    { key: 'status', header: 'Status', width: '110px' },
    { key: 'actions', header: '', width: '56px', align: 'right' }
  ];

  ngOnInit(): void {
    this.breadcrumb.set([{ label: 'Rate Master' }, { label: 'CP Box Rates' }]);
    this.masters.branchDirectory().pipe(catchError(() => of([]))).subscribe((list) =>
      this.branchOpts.set(list.filter((b) => b.branchType === 'CP')
        .map((b) => ({ value: b.id, label: `${b.branchName} (${b.branchCode})` }))));
    this.masters.options('states').subscribe((o) => this.stateOpts.set(o));

    // switchMap: only the latest answer counts when the CP changes quickly. The error is caught
    // inside, so one failed load shows a message and leaves the next load working.
    this.reload$.pipe(
      switchMap(() => this.service.list(this.branchId()).pipe(catchError((e) => {
        this.fail(e, 'Could not load the rates.');
        return of([] as CpBoxRate[]);
      }))),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe((rates) => { this.rates.set(rates); this.loading.set(false); });

    this.branchCtl.valueChanges.pipe(
      switchMap((id) => {
        this.onBranch(id);
        return id ? this.branches.getSilently(id).pipe(catchError(() => of(null))) : of(null);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe((branch) => this.perKg.set(branch?.rateType === 'PER_KG'));

    this.form.controls.stateId.valueChanges.pipe(
      switchMap((stateId) => {
        this.form.controls.districtId.setValue(null);
        this.districtOpts.set([]);
        return stateId
          ? this.masters.masterOptionsScoped('districts', { stateId }).pipe(catchError((e) => {
            this.fail(e, 'Could not load districts.');
            return of([] as SelectOption[]);
          }))
          : of([] as SelectOption[]);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe((options) => this.setDistricts(options));
  }

  private onBranch(id: string): void {
    this.branchId.set(id);
    this.perKg.set(false);
    this.rates.set([]);
    this.closeForm();
    this.closePreview();
    if (id) this.load();
  }

  private load(): void {
    this.loading.set(true);
    this.reload$.next();
  }

  private fail(e: HttpErrorResponse, fallback: string): void {
    this.notify.error(e?.error?.message ?? fallback);
  }

  // ---- add / edit ---------------------------------------------------------------
  add(): void {
    if (!this.branchId()) return;
    this.editing.set(null);
    this.form.reset({ odaCharge: DEFAULT_ODA_CHARGE });
    this.formOpen.set(true);
  }

  edit(rate: CpBoxRate): void {
    this.form.reset();
    this.editing.set(rate);
    // A rate carries no state id, so the State is found by its name in the "Name (CODE)" labels.
    const state = this.stateOpts().find((o) => o.label.startsWith(`${rate.stateName} (`));
    this.form.controls.stateId.setValue(state?.value ?? null);
    this.form.patchValue({
      districtId: rate.districtId, ratePerBox: rate.ratePerBox,
      odaApplicable: rate.odaApplicable, odaCharge: rate.odaCharge
    }, { emitEvent: false });
    this.setDistricts(this.districtOpts());
    this.formOpen.set(true);
  }

  /** Keeps the edited rate's own district on offer, even before (or without) its State's list. */
  private setDistricts(options: SelectOption[]): void {
    const rate = this.editing();
    const stateId = this.form.controls.stateId.value;
    const ownState = this.stateOpts().find((o) => o.value === stateId)?.label.startsWith(`${rate?.stateName} (`);
    if (rate && (!stateId || ownState)) {
      if (!options.some((o) => o.value === rate.districtId)) {
        options = [{ value: rate.districtId, label: rate.districtName ?? rate.districtId }, ...options];
      }
      // The State change that loaded this list cleared the district; put the rate's own back.
      if (!this.form.controls.districtId.value) this.form.controls.districtId.setValue(rate.districtId);
    }
    this.districtOpts.set(options);
  }

  closeForm(): void {
    this.formOpen.set(false);
    this.editing.set(null);
    this.saving.set(false);
  }

  save(): void {
    if (this.form.invalid) { this.form.markAllAsTouched(); this.notify.error(formProblems(this.form)); return; }
    const v = this.form.getRawValue();
    const rate = this.editing();
    // A cleared number box must not become 0: null lets the server keep or default the charge.
    const oda: unknown = v.odaCharge;
    const body: SaveCpBoxRateRequest = {
      branchId: rate?.branchId ?? this.branchId(),
      districtId: v.districtId as string, ratePerBox: Number(v.ratePerBox),
      odaApplicable: v.odaApplicable,
      odaCharge: oda === '' || oda === null || oda === undefined ? null : Number(oda),
      ...(rate ? { version: rate.version } : {})
    };
    this.saving.set(true);
    (rate ? this.service.update(rate.id, body) : this.service.create(body)).subscribe({
      next: () => {
        this.notify.success(rate ? 'Box rate saved.' : 'Box rate added.');
        this.closeForm();
        this.load();
      },
      error: (e) => { this.saving.set(false); this.fail(e, 'Could not save the rate.'); }
    });
  }

  // ---- row actions --------------------------------------------------------------
  setStatus(rate: CpBoxRate, op: 'activate' | 'deactivate'): void {
    this.service[op](rate.id).subscribe({
      next: () => { this.notify.success(`Rate ${op}d.`); this.load(); },
      error: (e) => this.fail(e, `Could not ${op} the rate.`)
    });
  }

  remove(rate: CpBoxRate): void {
    this.dialogService.confirm({
      title: 'Delete this rate?',
      message: `The box rate for ${rate.districtName ?? 'this district'} will be removed.`,
      confirmLabel: 'Delete', danger: true
    }).subscribe((confirmed) => {
      if (!confirmed) return;
      this.service.remove(rate.id).subscribe({
        next: () => { this.notify.success('Rate deleted.'); this.load(); },
        error: (e) => this.fail(e, 'Could not delete the rate.')
      });
    });
  }

  // ---- Excel --------------------------------------------------------------------
  downloadTemplate(): void {
    this.service.template().subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = 'cp-box-rates-template.xlsx';
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      },
      error: (err: unknown) => this.notify.error(withReason('Could not download the template.', err))
    });
  }

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    // So that picking the same (corrected) file again still fires a change.
    input.value = '';
    const branchId = this.branchId();
    if (!file || !branchId) return;
    this.closePreview();
    this.file = file;
    this.previewing.set(true);
    this.service.preview(branchId, file).subscribe({
      next: (result) => {
        if (!this.isCurrent(branchId, file)) return;
        this.preview.set(result);
        this.previewing.set(false);
      },
      error: (e) => {
        if (!this.isCurrent(branchId, file)) return;
        this.previewing.set(false);
        this.fail(e, 'Could not read the file.');
      }
    });
  }

  commit(): void {
    const file = this.file;
    // A change of CP closes the preview, so this is the CP it was read under.
    const branchId = this.branchId();
    if (!file || !this.hasOkRows()) return;
    this.importing.set(true);
    this.service.import(branchId, file).subscribe({
      next: (result) => {
        this.notify.success(`Import complete: ${result.okDistricts} district(s) saved, ${result.failedRows} row(s) failed.`);
        // The rates changed even if the preview was closed, so the list reloads before that check.
        if (this.branchId() === branchId) this.load();
        if (!this.isCurrent(branchId, file)) return;
        this.preview.set(result);
        this.imported.set(true);
        this.importing.set(false);
      },
      error: (e) => {
        if (this.isCurrent(branchId, file)) this.importing.set(false);
        this.fail(e, 'Import failed.');
      }
    });
  }

  /** False once the CP changed or the upload was closed: its late answer is not shown. */
  private isCurrent(branchId: string, file: File): boolean {
    return this.branchId() === branchId && this.file === file;
  }

  closePreview(): void {
    this.file = null;
    this.preview.set(null);
    this.imported.set(false);
    this.previewing.set(false);
    this.importing.set(false);
  }
}
