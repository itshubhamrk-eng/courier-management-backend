import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { NotificationService } from '@core/services/notification.service';
import { ZoneRateImportSummary } from '@core/models/pricing-zone.model';
import { BusinessCustomerService } from './business-customer.service';
import { withReason } from '@shared/utils/error-reason.util';

type Stage = 'pick' | 'previewing' | 'previewed' | 'importing' | 'imported';

/**
 * Pricing zones and their rate cards from one Excel sheet: one row per zone of a TBB customer
 * (Customer Code, Zone Name, districts / cities, charges, up to five per-kg slabs). Preview
 * resolves every name and checks every number and saves nothing; Import creates or updates
 * each zone (adding new districts, replacing its rate card), row by row.
 */
@Component({
  selector: 'app-zone-rate-import-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, MatIconModule, UiButton],
  template: `
    <div class="imp">
      <h2 class="text-h2">Upload Zones &amp; Rates</h2>
      <p class="text-caption">One row per zone of a TBB customer: Customer Code, Zone Name, Districts or Cities,
        charges and up to 5 weight slabs. A zone the customer already has is updated — new districts are added and
        the rate card is replaced. Use Zone Type REST_OF_STATE / OUT_OF_STATE for the two catch-all zones.</p>

      @if (stage() === 'pick' || stage() === 'previewing') {
        <div class="picker">
          <button type="button" class="picker__btn" (click)="downloadTemplate()">
            <mat-icon>download</mat-icon> Download template (.xlsx)
          </button>
          <button type="button" class="picker__btn" (click)="fileInput.click()">
            <mat-icon>upload_file</mat-icon> {{ file() ? file()!.name : 'Choose filled sheet (.xlsx)' }}
          </button>
          <input #fileInput type="file" accept=".xlsx,.xls" hidden (change)="onFile($event)" />
        </div>
      }

      @if (summary(); as s) {
        <div class="summary">
          <span class="chip">Rows: {{ s.totalRows }}</span>
          <span class="chip chip--ok">{{ s.dryRun ? 'Will save' : 'Saved' }}: {{ s.succeeded }}</span>
          <span class="chip chip--err">Errors: {{ s.failed }}</span>
          <span class="chip">{{ s.dryRun ? 'Preview — nothing saved yet' : 'Saved' }}</span>
        </div>
        <div class="rows app-scroll">
          <table class="rtbl">
            <thead><tr><th class="w-src">From</th><th class="w-code">Customer</th><th class="w-zone">Zone</th><th class="w-out">Result</th><th>Details</th></tr></thead>
            <tbody>
              @for (r of s.rows; track r.source) {
                <tr [class.err]="r.outcome === 'ERROR'">
                  <td>{{ r.source }}</td>
                  <td>{{ r.customerCode }}</td>
                  <td>{{ r.zoneName }}</td>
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
          <app-button variant="stroked" (pressed)="back()">Change file</app-button>
        }
        <span class="grow"></span>
        <app-button variant="stroked" (pressed)="close()">{{ stage() === 'imported' ? 'Done' : 'Cancel' }}</app-button>
        @if (stage() === 'pick' || stage() === 'previewing') {
          <app-button icon="visibility" [disabled]="!file()" [loading]="stage() === 'previewing'" (pressed)="preview()">Preview</app-button>
        }
        @if (stage() === 'previewed' || stage() === 'importing') {
          <app-button icon="cloud_upload" [disabled]="!summary() || summary()!.succeeded === 0" [loading]="stage() === 'importing'"
                      (pressed)="commit()">Save {{ summary()?.succeeded ?? 0 }} zones</app-button>
        }
      </div>
    </div>
  `,
  styles: [`
    .imp { padding:24px; box-sizing:border-box; display:flex; flex-direction:column; gap:14px; }
    .picker { display:flex; gap:10px; flex-wrap:wrap; }
    .picker__btn { display:flex; align-items:center; gap:8px; height:44px; padding:0 16px;
      border:1px dashed var(--surface-border); border-radius:var(--r-field); background:var(--surface);
      color:var(--content-fg); font:500 17px var(--font-sans); cursor:pointer; }
    .picker__btn:hover { border-color:var(--brand-500); }
    .summary { display:flex; gap:8px; flex-wrap:wrap; }
    .chip { display:inline-flex; align-items:center; height:26px; padding:0 10px; border-radius:999px;
      background:var(--surface-muted); font:600 15px var(--font-sans); color:var(--content-fg); }
    .chip--ok { background:var(--success-bg); color:var(--success); }
    .chip--err { background:var(--danger-bg); color:var(--danger); }
    .rows { max-height:380px; overflow:auto; border:1px solid var(--surface-border); border-radius:var(--r-field); }
    .rtbl { width:100%; min-width:760px; table-layout:fixed; border-collapse:collapse; font:400 15px var(--font-sans); }
    .rtbl th { position:sticky; top:0; text-align:left; padding:8px 10px; background:var(--surface-muted); font:600 14px var(--font-sans); }
    .rtbl td { padding:6px 10px; border-top:1px solid var(--surface-border); word-break:break-word; vertical-align:top; }
    .rtbl .w-src { width:100px; } .rtbl .w-code { width:130px; } .rtbl .w-zone { width:150px; } .rtbl .w-out { width:110px; }
    .rtbl tr.err td { background:var(--danger-bg); color:var(--danger); }
    .imp__actions { display:flex; align-items:center; gap:10px; }
    .grow { flex:1; }
  `]
})
export class ZoneRateImportDialog {
  readonly ref = inject(MatDialogRef<ZoneRateImportDialog>);
  private readonly service = inject(BusinessCustomerService);
  private readonly notify = inject(NotificationService);

  readonly stage = signal<Stage>('pick');
  readonly file = signal<File | null>(null);
  readonly summary = signal<ZoneRateImportSummary | null>(null);

  onFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.file.set(input.files?.[0] ?? null);
    this.summary.set(null);
    input.value = '';
  }

  outcomeLabel(outcome: string): string {
    return ({ WOULD_CREATE: 'New zone', WOULD_UPDATE: 'Update zone', CREATED: 'Created', UPDATED: 'Updated', ERROR: 'Error' } as Record<string, string>)[outcome] ?? outcome;
  }

  downloadTemplate(): void {
    this.service.downloadZoneRateTemplate().subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = 'tbb-zone-rates-template.xlsx';
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      },
      error: (err: unknown) => this.notify.error(withReason('Could not download the template.', err))
    });
  }

  preview(): void {
    const file = this.file();
    if (!file) return;
    this.stage.set('previewing');
    this.service.previewZoneRateImport(file).subscribe({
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
    this.service.commitZoneRateImport(file).subscribe({
      next: (s) => {
        this.summary.set(s);
        this.stage.set('imported');
        this.notify.success(`Import complete: ${s.succeeded} saved, ${s.failed} failed.`);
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
}
