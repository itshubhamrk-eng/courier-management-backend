import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { DeliveryAttempt, DeliveryFailureReason } from '@core/models/shipment.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { ShipmentMovementService } from '../shipment-movement.service';
import { FAILURE_REASONS, MAX_DELIVERY_ATTEMPTS } from './not-delivered.util';

export interface NotDeliveredData {
  shipmentId: string;
  shipmentNumber: string;
}

/**
 * "Not delivered" for a parcel on a DRS — the website's copy of the Ambox app's "Could not
 * deliver" (failed_delivery.dart): one reason, remarks required for Other, then the server
 * counts the attempt. Attempts before the last send the parcel back for the next DRS; the
 * last returns it to origin (RTO). Closes with the recorded attempt, or undefined when
 * cancelled. A refusal keeps the dialog open with the server's own message.
 */
@Component({
  selector: 'app-not-delivered-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatDialogModule, MatIconModule, UiButton],
  template: `
    <form class="nd" (ngSubmit)="submit()">
      <div class="nd__head">
        <mat-icon class="nd__icon">report_problem</mat-icon>
        <div>
          <h2 class="text-h2" id="nd-title">Could not deliver?</h2>
          <p class="text-caption">{{ data.shipmentNumber }}@if (nextAttempt(); as n) { · Attempt {{ n }} of {{ maxAttempts() }}}</p>
        </div>
      </div>

      <fieldset class="nd__reasons" [disabled]="saving()">
        <legend class="nd__label">Reason</legend>
        @for (r of reasons; track r.value) {
          <label class="nd__reason">
            <input type="radio" name="reason" [attr.value]="r.value" [checked]="reason() === r.value"
                   (change)="choose(r.value)" />
            {{ r.label }}
          </label>
        }
      </fieldset>

      <label class="nd__label" for="nd-remarks">{{ reason() === 'OTHER' ? 'Remarks (required)' : 'Remarks (optional)' }}</label>
      <textarea id="nd-remarks" class="nd__remarks" rows="2" maxlength="400" name="remarks"
                [attr.aria-required]="reason() === 'OTHER' ? 'true' : null"
                [disabled]="saving()" [value]="remarks()" (input)="onRemarks($event)"></textarea>

      <p class="nd__note">
        @if (isLastAttempt()) {
          This is the last allowed attempt: the shipment will be returned to origin (RTO).
        } @else {
          The server counts this attempt and sends the parcel back for the next DRS. After {{ maxAttempts() }} failed attempts the shipment is returned to origin.
        }
      </p>

      @if (error(); as e) { <p class="nd__error" role="alert">{{ e }}</p> }

      <div class="nd__actions">
        <app-button variant="stroked" type="button" [disabled]="saving()" (pressed)="ref.close()">Cancel</app-button>
        <app-button type="submit" variant="danger" icon="report_problem" [loading]="saving()">Mark not delivered</app-button>
      </div>
    </form>
  `,
  styles: [`
    .nd { padding:28px; width:480px; max-width:92vw; display:flex; flex-direction:column; gap:14px; }
    .nd__head { display:flex; gap:14px; align-items:flex-start; }
    .nd__icon { color:var(--danger); background:var(--danger-bg); border-radius:14px; padding:8px;
      box-sizing:content-box; font-size:28px; width:28px; height:28px; }
    .nd__reasons { border:0; margin:0; padding:0; display:flex; flex-direction:column; gap:6px; }
    .nd__label { font:600 15px var(--font-sans); color:var(--content-muted); padding:0; }
    .nd__reason { display:flex; align-items:center; gap:10px; font:400 16px var(--font-sans); color:var(--content-fg); cursor:pointer; }
    .nd__remarks { font:400 16px var(--font-sans); padding:8px 10px; border:1px solid var(--surface-border);
      border-radius:var(--r-field); resize:vertical; background:var(--surface); color:var(--content-fg); }
    .nd__note { margin:0; font:400 15px var(--font-sans); color:var(--content-muted); }
    .nd__error { margin:0; font:600 15px var(--font-sans); color:var(--danger); }
    .nd__actions { display:flex; justify-content:flex-end; gap:10px; }
  `]
})
export class NotDeliveredDialog implements OnInit {
  readonly ref = inject(MatDialogRef<NotDeliveredDialog, DeliveryAttempt | undefined>);
  readonly data = inject<NotDeliveredData>(MAT_DIALOG_DATA);
  private readonly movement = inject(ShipmentMovementService);

  /** A getter, not a field: read at render time, so module load order cannot leave it unset. */
  protected get reasons() { return FAILURE_REASONS; }
  protected readonly reason = signal<DeliveryFailureReason | null>(null);
  protected readonly remarks = signal('');
  protected readonly error = signal<string | null>(null);
  protected readonly saving = signal(false);
  /** Earlier failed attempts; null until read (or when the read fails — then no count is shown). */
  private readonly previous = signal<DeliveryAttempt[] | null>(null);

  protected readonly maxAttempts = computed(() => this.previous()?.[0]?.maxAttempts ?? MAX_DELIVERY_ATTEMPTS);
  protected readonly nextAttempt = computed(() => {
    const p = this.previous();
    return p ? p.length + 1 : null;
  });
  protected readonly isLastAttempt = computed(() => {
    const n = this.nextAttempt();
    return n !== null && n >= this.maxAttempts();
  });

  ngOnInit(): void {
    this.movement.deliveryAttempts(this.data.shipmentId).subscribe({
      next: (list) => this.previous.set(list ?? []),
      error: () => this.previous.set(null)
    });
  }

  protected choose(r: DeliveryFailureReason): void {
    this.reason.set(r);
    this.error.set(null);
  }

  protected onRemarks(e: Event): void {
    this.remarks.set((e.target as HTMLTextAreaElement).value);
    this.error.set(null);
  }

  submit(): void {
    if (this.saving()) return;
    const reason = this.reason();
    if (!reason) { this.error.set('Choose why the delivery failed.'); return; }
    const remarks = this.remarks().trim();
    if (reason === 'OTHER' && !remarks) { this.error.set('Add remarks for "Other".'); return; }

    this.saving.set(true);
    this.error.set(null);
    this.movement.recordFailedDelivery(this.data.shipmentId, reason, remarks).subscribe({
      next: (attempt) => { this.saving.set(false); this.ref.close(attempt); },
      error: (e: HttpErrorResponse) => {
        this.saving.set(false);
        this.error.set(e.status === 0 || e.status >= 502
          ? 'The server did not answer in time. The attempt may or may not have been recorded: open the shipment and check its history before trying again.'
          : (e.error?.message ?? 'Could not record the failed delivery.'));
      }
    });
  }
}
