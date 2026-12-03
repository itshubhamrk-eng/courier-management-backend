import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { toSignal } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { NotificationService } from '@core/services/notification.service';
import { CopyPricingSetupResponse, CopyTargetResult } from '@core/models/pricing-zone.model';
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
        districts, cities and rate card. The catch-all zones' rates go onto each target's own catch-all zones. Each
        target is copied or refused on its own: a customer that clashes with its existing zones gets nothing, and the
        others are still copied.</p>

      @if (!result()) {
        <app-select [control]="source" label="Copy from (source customer)" [options]="customerOptions()" placeholder="Select a customer" />
        <app-select [control]="targets" label="Copy to (target customers)" [options]="targetOptions()" [multiple]="true" placeholder="Select one or more customers" />
      } @else {
        <div class="res">
          @for (r of rows(); track r.targetCustomerId) {
            <div class="res__row">
              <strong>{{ r.label }}</strong>
              @if (r.copied) {
                <span class="chip chip--ok">Zones: {{ r.zonesCreated }}</span>
                <span class="chip chip--ok">Locations: {{ r.locationsCreated }}</span>
                <span class="chip chip--ok">Rate cards: {{ r.ratesCopied }}</span>
              } @else {
                <span class="chip chip--err">Not copied</span>
                <span class="res__err">{{ r.error }}</span>
              }
            </div>
          }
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
    .res { display:flex; flex-direction:column; gap:10px; max-height:320px; overflow:auto; }
    .res__row { display:flex; align-items:center; gap:8px; flex-wrap:wrap; }
    .res__err { flex-basis:100%; color:var(--danger); font:500 15px var(--font-sans); }
    .chip--err { background:var(--danger-bg); color:var(--danger); }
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
  readonly targets = new FormControl<string[]>(this.data?.targetCustomerId ? [this.data.targetCustomerId] : [], { nonNullable: true });
  readonly customerOptions = signal<SelectOption[]>([]);
  readonly saving = signal(false);
  readonly result = signal<CopyPricingSetupResponse | null>(null);

  private readonly sourceId = toSignal(this.source.valueChanges, { initialValue: this.source.value });
  private readonly targetIds = toSignal(this.targets.valueChanges, { initialValue: this.targets.value });

  /** The source customer is never offered as the target. */
  readonly targetOptions = computed(() => this.customerOptions().filter((o) => o.value !== this.sourceId()));
  readonly canSubmit = computed(() => !!this.sourceId() && this.targetIds().some((t) => t !== this.sourceId()));

  /** Result rows with each target's customer label, in the order the server answered. */
  readonly rows = computed(() => (this.result()?.results ?? []).map((r: CopyTargetResult) => ({
    ...r, label: this.customerOptions().find((o) => o.value === r.targetCustomerId)?.label ?? r.targetCustomerId
  })));

  ngOnInit(): void {
    this.service.businessCustomers().subscribe((page) =>
      this.customerOptions.set(page.content.map((c) => ({ value: c.id, label: `${c.customerCode} · ${c.displayName}` }))));
    this.source.valueChanges.subscribe((id) => {
      if (id) this.targets.setValue(this.targets.value.filter((t) => t !== id));
    });
  }

  submit(): void {
    const sourceCustomerId = this.source.value;
    if (!sourceCustomerId || !this.canSubmit()) return;
    this.saving.set(true);
    this.service.copySetup({ sourceCustomerId, targetCustomerIds: this.targets.value }).subscribe({
      next: (r) => { this.result.set(r); this.saving.set(false); },
      error: (e: HttpErrorResponse) => {
        this.saving.set(false);
        this.notify.error(e?.error?.message ?? 'Could not copy the rates.');
      }
    });
  }

  close(): void {
    this.ref.close((this.result()?.results ?? []).some((r) => r.copied));
  }
}
