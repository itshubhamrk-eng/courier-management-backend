import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { NotificationService } from '@core/services/notification.service';
import { BillingFrequency, CustomerImportOptions, CustomerImportSummary, CustomerPaymentMode } from '@core/models/customer.model';
import { CustomerService } from '../customer.service';
import { withReason } from '@shared/utils/error-reason.util';

type Stage = 'pick' | 'previewing' | 'previewed' | 'importing' | 'imported';
/** full: the template sheet, every row a complete TBB customer. locations: one firm's address sheet. */
type Mode = 'full' | 'locations';

/**
 * Import one firm's locations (depots, branches) from its own address sheet — each row becomes
 * a separate TBB customer. The backend finds the columns by header (a code column such as
 * "Depot Code", Address and Pin Code required; GSTIN, City, State, Mobile, Contact Person,
 * Email optional), reads every sheet, and lets a later sheet's row replace an earlier one for
 * the same code. Preview writes nothing; Import creates the customers, skipping codes already
 * on file, so re-running a corrected sheet only adds what is missing.
 */
@Component({
  selector: 'app-customer-import-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MatDialogModule, MatIconModule, UiButton, UiInput, UiSelect],
  template: `
    <div class="imp">
      <h2 class="text-h2">Import TBB Customers</h2>
      @if (stage() === 'pick') {
        <div class="modes" role="tablist">
          <button type="button" role="tab" class="mode" [class.mode--on]="mode() === 'full'" (click)="setMode('full')">Full customer sheet</button>
          <button type="button" role="tab" class="mode" [class.mode--on]="mode() === 'locations'" (click)="setMode('locations')">One firm's locations</button>
        </div>
      }
      @if (mode() === 'full') {
        <p class="text-caption">Fill one row per customer in the template — company, contact, mobile, GSTIN, payment mode,
          billing cycle and billing address — and upload it. Nothing else to type here. Preview shows every row first;
          a Customer Code already on file is skipped.</p>
        @if (stage() === 'pick' || stage() === 'previewing') {
          <div class="picker">
            <button type="button" class="picker__btn" (click)="downloadTemplate()">
              <mat-icon>download</mat-icon> Download template (.xlsx)
            </button>
            <button type="button" class="picker__btn" (click)="fullFile.click()">
              <mat-icon>upload_file</mat-icon> {{ file() ? file()!.name : 'Choose filled sheet (.xlsx)' }}
            </button>
            <input #fullFile type="file" accept=".xlsx,.xls" hidden (change)="onFile($event)" />
          </div>
        }
      } @else {
      <p class="text-caption">One firm's depots or branches from its address sheet — each row becomes its own TBB customer,
        named "Company - Code City" with code "PREFIX-Code". Needed columns: a code (e.g. Depot Code), Address, Pin Code;
        GSTIN is required for TBB. Every sheet is read; a later sheet replaces an earlier one for the same code.</p>

      @if (stage() === 'pick' || stage() === 'previewing') {
        <div class="grid">
          <app-input [control]="form.controls.companyName" label="Company name *" placeholder="e.g. Welmade Locking Systems Pvt. Ltd." />
          <app-input [control]="form.controls.codePrefix" label="Customer code prefix *" placeholder="e.g. WELMADE" />
          <app-input [control]="form.controls.mobile" type="tel" [mobile]="true" label="Mobile for all locations"
                     placeholder="Shared by every location without its own" />
          <app-select [control]="form.controls.paymentMode" label="Payment mode" [options]="paymentModes" />
          @if (form.controls.paymentMode.value === 'CREDIT') {
            <app-select [control]="form.controls.billingFrequency" label="Billing cycle" [options]="frequencies" />
          }
        </div>
        <div class="picker">
          <button type="button" class="picker__btn" (click)="fileInput.click()">
            <mat-icon>upload_file</mat-icon> {{ file() ? file()!.name : 'Choose Excel file (.xlsx)' }}
          </button>
          <input #fileInput type="file" accept=".xlsx,.xls" hidden (change)="onFile($event)" />
        </div>
      }
      }

      @if (summary(); as s) {
        <div class="summary">
          <span class="chip">Locations: {{ s.totalLocations }}</span>
          <span class="chip chip--ok">{{ s.dryRun ? 'Will create' : 'Created' }}: {{ s.succeeded }}</span>
          <span class="chip">Skipped (already exist): {{ s.skipped }}</span>
          <span class="chip chip--err">Errors: {{ s.failed }}</span>
          <span class="chip">{{ s.dryRun ? 'Preview — nothing saved yet' : 'Saved' }}</span>
        </div>
        <div class="rows app-scroll">
          <table class="rtbl">
            <thead><tr><th class="w-src">From</th><th class="w-code">Code</th><th>Customer</th><th class="w-pin">Pin</th><th class="w-out">Result</th><th>Note</th></tr></thead>
            <tbody>
              @for (r of s.rows; track r.source) {
                <tr [class.err]="r.outcome === 'ERROR'" [class.skip]="r.outcome === 'SKIPPED'">
                  <td>{{ r.source }}</td>
                  <td>{{ r.customerCode }}</td>
                  <td>{{ r.customerName }}</td>
                  <td>{{ r.pincode }}</td>
                  <td>{{ outcomeLabel(r.outcome) }}</td>
                  <td>{{ r.message || '—' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }

      <div class="imp__actions">
        @if (stage() === 'previewed') {
          <app-button variant="stroked" (pressed)="back()">Change file or settings</app-button>
        }
        <span class="grow"></span>
        <app-button variant="stroked" (pressed)="close()">{{ stage() === 'imported' ? 'Done' : 'Cancel' }}</app-button>
        @if (stage() === 'pick' || stage() === 'previewing') {
          <app-button icon="visibility" [disabled]="!canPreview()" [loading]="stage() === 'previewing'" (pressed)="preview()">Preview</app-button>
        }
        @if (stage() === 'previewed' || stage() === 'importing') {
          <app-button icon="cloud_upload" [disabled]="!summary() || summary()!.succeeded === 0" [loading]="stage() === 'importing'"
                      (pressed)="commit()">Import {{ summary()?.succeeded ?? 0 }} customers</app-button>
        }
      </div>
    </div>
  `,
  styles: [`
    .imp { padding:24px; box-sizing:border-box; display:flex; flex-direction:column; gap:14px; }
    .grid { display:grid; grid-template-columns:repeat(2, minmax(0, 1fr)); gap:12px 16px; }
    @media (max-width:700px) { .grid { grid-template-columns:1fr; } }
    .picker { display:flex; gap:10px; flex-wrap:wrap; }
    .modes { display:flex; gap:6px; padding:4px; background:var(--surface-muted); border-radius:12px; width:max-content; max-width:100%; }
    .mode { border:0; background:transparent; padding:8px 14px; border-radius:9px; font:600 15px var(--font-sans);
      color:var(--content-muted); cursor:pointer; }
    .mode--on { background:var(--surface-card, #fff); color:var(--content-fg); box-shadow:0 1px 3px rgba(0,0,0,.12); }
    .picker__btn { display:flex; align-items:center; gap:8px; height:44px; padding:0 16px;
      border:1px dashed var(--surface-border); border-radius:var(--r-field); background:var(--surface);
      color:var(--content-fg); font:500 17px var(--font-sans); cursor:pointer; }
    .picker__btn:hover { border-color:var(--brand-500); }
    .summary { display:flex; gap:8px; flex-wrap:wrap; }
    .chip { display:inline-flex; align-items:center; height:26px; padding:0 10px; border-radius:999px;
      background:var(--surface-muted); font:600 15px var(--font-sans); color:var(--content-fg); }
    .chip--ok { background:var(--success-bg); color:var(--success); }
    .chip--err { background:var(--danger-bg); color:var(--danger); }
    .rows { max-height:360px; overflow:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .rtbl { width:100%; min-width:720px; table-layout:fixed; border-collapse:collapse; font:400 15px var(--font-sans); }
    .rtbl th { position:sticky; top:0; text-align:left; padding:8px 10px; background:var(--surface-muted); font:600 14px var(--font-sans); }
    .rtbl td { padding:6px 10px; border-top:1px solid var(--surface-border); word-break:break-word; vertical-align:top; }
    .rtbl .w-src { width:130px; } .rtbl .w-code { width:130px; } .rtbl .w-pin { width:70px; } .rtbl .w-out { width:100px; }
    .rtbl tr.err td { background:var(--danger-bg); color:var(--danger); }
    .rtbl tr.skip td { color:var(--content-muted); }
    .imp__actions { display:flex; align-items:center; gap:10px; }
    .grow { flex:1; }
  `]
})
export class CustomerImportDialog {
  readonly ref = inject(MatDialogRef<CustomerImportDialog>);
  private readonly service = inject(CustomerService);
  private readonly notify = inject(NotificationService);

  readonly stage = signal<Stage>('pick');
  readonly mode = signal<Mode>('full');
  readonly file = signal<File | null>(null);
  readonly summary = signal<CustomerImportSummary | null>(null);

  readonly paymentModes: SelectOption[] = [
    { value: 'CREDIT', label: 'TBB — credit, billed later' },
    { value: 'PAID', label: 'Paid at booking' },
    { value: 'TOPAY', label: 'To Pay (receiver pays)' }
  ];
  readonly frequencies: SelectOption[] = [
    { value: 'MONTHLY', label: 'Monthly' },
    { value: 'FIFTEEN_DAYS', label: 'Every 15 days' },
    { value: 'WEEKLY', label: 'Weekly' }
  ];

  readonly form = new FormGroup({
    companyName: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(100)] }),
    codePrefix: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.pattern(/^[A-Za-z0-9_-]{2,30}$/)] }),
    mobile: new FormControl('', { nonNullable: true, validators: [Validators.pattern(/^[+]?[0-9 -]{7,20}$/)] }),
    paymentMode: new FormControl<CustomerPaymentMode>('CREDIT', { nonNullable: true }),
    billingFrequency: new FormControl<BillingFrequency>('MONTHLY', { nonNullable: true })
  });
  private readonly formStatus = toSignal(this.form.statusChanges, { initialValue: this.form.status });
  readonly canPreview = computed(() => !!this.file() && (this.mode() === 'full' || this.formStatus() === 'VALID'));

  setMode(mode: Mode): void {
    this.mode.set(mode);
    this.file.set(null);
    this.summary.set(null);
  }

  downloadTemplate(): void {
    this.service.downloadImportTemplate().subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = 'tbb-customers-template.xlsx';
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      },
      error: (err: unknown) => this.notify.error(withReason('Could not download the template.', err))
    });
  }

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.file.set(input.files?.[0] ?? null);
    this.summary.set(null);
  }

  outcomeLabel(outcome: string): string {
    return ({ WOULD_CREATE: 'Will create', CREATED: 'Created', SKIPPED: 'Skipped', ERROR: 'Error' } as Record<string, string>)[outcome] ?? outcome;
  }

  preview(): void {
    const file = this.file();
    if (!file || !this.canPreview()) return;
    this.stage.set('previewing');
    const call = this.mode() === 'full' ? this.service.previewFullImport(file) : this.service.previewImport(file, this.options());
    call.subscribe({
      next: (s) => { this.summary.set(s); this.stage.set('previewed'); },
      error: (e: HttpErrorResponse) => {
        this.stage.set('pick');
        this.notify.error(e?.error?.message ?? 'Could not read the file.');
      }
    });
  }

  commit(): void {
    const file = this.file();
    if (!file) return;
    this.stage.set('importing');
    const call = this.mode() === 'full' ? this.service.commitFullImport(file) : this.service.commitImport(file, this.options());
    call.subscribe({
      next: (s) => {
        this.summary.set(s);
        this.stage.set('imported');
        this.notify.success(`Import complete: ${s.succeeded} created, ${s.skipped} skipped, ${s.failed} failed.`);
      },
      error: (e: HttpErrorResponse) => {
        this.stage.set('previewed');
        this.notify.error(e?.error?.message ?? 'Import failed.');
      }
    });
  }

  back(): void {
    this.summary.set(null);
    this.stage.set('pick');
  }

  close(): void {
    this.ref.close(this.stage() === 'imported' && (this.summary()?.succeeded ?? 0) > 0);
  }

  private options(): CustomerImportOptions {
    const v = this.form.getRawValue();
    return { ...v, companyName: v.companyName.trim(), codePrefix: v.codePrefix.trim().toUpperCase(), mobile: v.mobile.trim() };
  }
}
