import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { toSignal } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { NotificationService } from '@core/services/notification.service';
import { CopyPricingSetupResponse } from '@core/models/pricing-zone.model';
import { BusinessCustomerService } from './business-customer.service';

/**
 * Copy one TBB customer's whole pricing setup — zones, their districts/cities and rate cards —
 * to another. All-or-nothing: if anything clashes with the target's existing setup, nothing is
 * copied and the server's message lists every clash.
 */
@Component({
  selector: 'app-copy-rates-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, MatDialogModule, UiButton, UiSelect],
  template: `
    <div class="cp">
      <h2 class="text-h2">Copy rates from another customer</h2>
      <p class="text-caption">Every active pricing zone of the source customer is added to the target, with its
        districts, cities and rate card. The catch-all zones' rates go onto the target's own catch-all zones. If
        anything clashes with the target's existing zones, nothing is copied.</p>

      @if (!result()) {
        <app-select [control]="source" label="Copy from (source customer)" [options]="customerOptions()" placeholder="Select a customer" />
        <app-select [control]="target" label="Copy to (target customer)" [options]="targetOptions()" placeholder="Select a customer" />
      } @else {
        <div class="res">
          <span class="chip chip--ok">Zones created: {{ result()!.zonesCreated }}</span>
          <span class="chip chip--ok">Locations: {{ result()!.locationsCreated }}</span>
          <span class="chip chip--ok">Rate cards: {{ result()!.ratesCopied }}</span>
        </div>
      }

      <div class="cp__actions">
        <app-button variant="stroked" (pressed)="close()">{{ result() ? 'Done' : 'Cancel' }}</app-button>
        @if (!result()) {
          <app-button icon="content_copy" [disabled]="!canSubmit()" [loading]="saving()" (pressed)="submit()">Copy rates</app-button>
        }
      </div>
    </div>
  `,
  styles: [`
    .cp { padding:24px; width:512px; max-width:90vw; box-sizing:border-box; display:flex; flex-direction:column; gap:14px; }
    .res { display:flex; gap:8px; flex-wrap:wrap; }
    .chip { display:inline-flex; align-items:center; height:26px; padding:0 10px; border-radius:999px;
      background:var(--surface-muted); font:600 15px var(--font-sans); color:var(--content-fg); }
    .chip--ok { background:var(--success-bg); color:var(--success); }
    .cp__actions { display:flex; justify-content:flex-end; gap:10px; }
  `]
})
export class CopyRatesDialog implements OnInit {
  private readonly ref = inject(MatDialogRef<CopyRatesDialog>);
  private readonly data = inject<{ targetCustomerId?: string } | null>(MAT_DIALOG_DATA, { optional: true });
  private readonly service = inject(BusinessCustomerService);
  private readonly notify = inject(NotificationService);

  readonly source = new FormControl<string | null>(null);
  readonly target = new FormControl<string | null>(this.data?.targetCustomerId ?? null);
  readonly customerOptions = signal<SelectOption[]>([]);
  readonly saving = signal(false);
  readonly result = signal<CopyPricingSetupResponse | null>(null);

  private readonly sourceId = toSignal(this.source.valueChanges, { initialValue: this.source.value });
  private readonly targetId = toSignal(this.target.valueChanges, { initialValue: this.target.value });

  /** The source customer is never offered as the target. */
  readonly targetOptions = computed(() => this.customerOptions().filter((o) => o.value !== this.sourceId()));
  readonly canSubmit = computed(() => !!this.sourceId() && !!this.targetId() && this.sourceId() !== this.targetId());

  ngOnInit(): void {
    this.service.businessCustomers().subscribe((page) =>
      this.customerOptions.set(page.content.map((c) => ({ value: c.id, label: `${c.customerCode} · ${c.displayName}` }))));
    this.source.valueChanges.subscribe((id) => {
      if (id && this.target.value === id) this.target.setValue(null);
    });
  }

  submit(): void {
    const sourceCustomerId = this.source.value;
    const targetCustomerId = this.target.value;
    if (!sourceCustomerId || !targetCustomerId || !this.canSubmit()) return;
    this.saving.set(true);
    this.service.copySetup({ sourceCustomerId, targetCustomerId }).subscribe({
      next: (r) => { this.result.set(r); this.saving.set(false); },
      error: (e: HttpErrorResponse) => {
        this.saving.set(false);
        this.notify.error(e?.error?.message ?? 'Could not copy the rates.');
      }
    });
  }

  close(): void {
    this.ref.close(this.result() !== null);
  }
}
