import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { EwayBillService } from '../eway-bill.service';
import { ewayBillNumberError } from '../gst.util';

/** Takes the number of a bill made on the portal, for a bill that could not be made here. */
@Component({
  selector: 'app-eway-bill-number-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, UiButton],
  template: `
    <h2 mat-dialog-title>Enter E-Way Bill number</h2>
    <mat-dialog-content>
      <p class="text-caption">For a bill made on the portal or by the sender. Nothing more is sent for this shipment's bill until a new vehicle is dispatched.</p>
      <div class="grid">
        <label>E-Way Bill number (12 or 14 digits)
          <input name="number" maxlength="20" inputmode="numeric" [value]="number()" (input)="number.set($any($event.target).value)" /></label>
        <label>Valid until (optional, as the portal shows it)
          <input name="validUntil" type="datetime-local" [value]="validUntil()" (input)="validUntil.set($any($event.target).value)" /></label>
      </div>
      @if (error(); as e) { <p class="err" role="alert">{{ e }}</p> }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <app-button variant="stroked" [disabled]="busy()" (pressed)="ref.close(false)">Close</app-button>
      <app-button [loading]="busy()" [disabled]="!ready()" (pressed)="save()">Save</app-button>
    </mat-dialog-actions>
  `,
  styles: [`
    mat-dialog-actions { gap:8px; }
    .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(200px,1fr)); gap:10px; }
    label { display:flex; flex-direction:column; gap:3px; font-size:14px; color:var(--content-muted); }
    input { height:36px; padding:0 8px; border:1px solid var(--surface-border); border-radius:8px; background:var(--surface); color:var(--content-fg); }
    .err { color:var(--danger); margin:10px 0 0; }
  `]
})
export class EwayBillNumberDialog {
  protected readonly ref = inject(MatDialogRef<EwayBillNumberDialog, boolean>);
  private readonly data = inject<{ id: string }>(MAT_DIALOG_DATA);
  private readonly bills = inject(EwayBillService);

  protected readonly number = signal('');
  protected readonly validUntil = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  private digits(): string { return this.number().replace(/\s/g, ''); }

  protected ready(): boolean { return ewayBillNumberError(this.digits()) === null; }

  protected save(): void {
    if (this.busy() || !this.ready()) return;
    this.busy.set(true);
    this.error.set(null);
    this.bills.enterNumber(this.data.id, this.digits(), this.validUntil() ? new Date(this.validUntil()).toISOString() : null).subscribe({
      next: () => { this.busy.set(false); this.ref.close(true); },
      error: (e: HttpErrorResponse) => { this.busy.set(false); this.error.set(e.error?.message ?? 'Could not save the number.'); }
    });
  }
}
