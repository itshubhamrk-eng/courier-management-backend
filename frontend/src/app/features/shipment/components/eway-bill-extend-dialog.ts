import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { EWAY_BILL_EXTEND_REASONS, EwayBillExtendReason } from '@core/models/shipment.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { EwayBillService } from '../eway-bill.service';

/** Asks for a longer validity: the true reason, where the goods are, and how far is left. */
@Component({
  selector: 'app-eway-bill-extend-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, UiButton],
  template: `
    <h2 mat-dialog-title>Extend E-Way Bill</h2>
    <mat-dialog-content>
      <p class="text-caption">Allowed from 8 hours before to 8 hours after the validity ends.</p>
      <div class="grid">
        <label>Reason
          <select name="reason" (change)="reason.set($any($event.target).value)">
            <option value="">Select…</option>
            @for (r of reasons; track r.value) { <option [value]="r.value" [selected]="reason() === r.value">{{ r.label }}</option> }
          </select></label>
        <label>Remaining distance (km)
          <input name="remainingKm" type="number" min="1" [value]="km() ?? ''" (input)="km.set(+$any($event.target).value || null)" /></label>
        <label>Goods are now at (place)
          <input name="place" maxlength="50" [value]="place()" (input)="place.set($any($event.target).value)" /></label>
        <label>Pincode there
          <input name="pincode" maxlength="6" inputmode="numeric" [value]="pincode()" (input)="pincode.set($any($event.target).value)" /></label>
        <label class="wide">Remarks
          <input name="remarks" maxlength="50" [value]="remarks()" (input)="remarks.set($any($event.target).value)" /></label>
      </div>
      @if (error(); as e) { <p class="err" role="alert">{{ e }}</p> }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <app-button variant="stroked" [disabled]="busy()" (pressed)="ref.close(false)">Close</app-button>
      <app-button [loading]="busy()" [disabled]="!ready()" (pressed)="save()">Extend</app-button>
    </mat-dialog-actions>
  `,
  styles: [`
    mat-dialog-actions { gap:8px; }
    .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(200px,1fr)); gap:10px; }
    .wide { grid-column:1 / -1; }
    label { display:flex; flex-direction:column; gap:3px; font-size:14px; color:var(--content-muted); }
    input, select { height:36px; padding:0 8px; border:1px solid var(--surface-border); border-radius:8px; background:var(--surface); color:var(--content-fg); }
    .err { color:var(--danger); margin:10px 0 0; }
  `]
})
export class EwayBillExtendDialog {
  protected readonly ref = inject(MatDialogRef<EwayBillExtendDialog, boolean>);
  private readonly data = inject<{ id: string }>(MAT_DIALOG_DATA);
  private readonly bills = inject(EwayBillService);

  protected readonly reasons = EWAY_BILL_EXTEND_REASONS;
  protected readonly reason = signal<EwayBillExtendReason | ''>('');
  protected readonly km = signal<number | null>(null);
  protected readonly place = signal('');
  protected readonly pincode = signal('');
  protected readonly remarks = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal<string | null>(null);

  protected ready(): boolean {
    return !!this.reason() && !!this.km() && !!this.place().trim() && /^[1-9]\d{5}$/.test(this.pincode().trim()) && !!this.remarks().trim();
  }

  protected save(): void {
    if (this.busy() || !this.ready()) return;
    this.busy.set(true);
    this.error.set(null);
    this.bills.extend(this.data.id, {
      reason: this.reason() as EwayBillExtendReason, remainingKm: Math.round(this.km()!), place: this.place().trim(),
      pincode: this.pincode().trim(), remarks: this.remarks().trim()
    }).subscribe({
      next: () => this.ref.close(true),
      error: (e: HttpErrorResponse) => { this.busy.set(false); this.error.set(e.error?.message ?? 'Could not extend the E-Way Bill.'); }
    });
  }
}
