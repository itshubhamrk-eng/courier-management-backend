import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { NotificationService } from '@core/services/notification.service';
import { BillingFirm, BillingFirmRequest } from '@core/models/customer-invoice.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiInput } from '@shared/components/ui-input/ui-input';
import { BusinessBillingService } from './business-billing.service';

/**
 * Billing firms: the extra legal firms (own name and GSTIN) a TBB invoice can be issued under.
 * The Company Profile is the default firm and is edited under Company Profile, not here.
 * Firms are never deleted — untick Active to stop offering one; its invoices keep their firm.
 */
@Component({
  selector: 'app-billing-firms',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, UiButton, UiCard, UiInput],
  template: `
    <app-card title="Billing firms" subtitle="Your Company Profile is the default firm. Add another firm (own name, GSTIN and invoice series) to pick it when you generate an invoice.">
      <table class="t">
        <thead><tr><th>Firm</th><th>GSTIN</th><th>Invoice series</th><th>Status</th><th></th></tr></thead>
        <tbody>
          <tr>
            <td><strong>{{ defaultName() }}</strong><div class="sub">Company Profile (default)</div></td>
            <td class="mono">{{ defaultGst() || '—' }}</td><td class="mono">BIyymm-0001</td><td>Active</td><td></td>
          </tr>
          @for (f of firms(); track f.id) {
            <tr [class.off]="!f.active">
              <td><strong>{{ f.firmName }}</strong>@if (f.address) { <div class="sub">{{ f.address }}</div> }</td>
              <td class="mono">{{ f.gstNumber || '—' }}</td>
              <td class="mono">{{ f.invoicePrefix }}yymm-0001</td>
              <td>{{ f.active ? 'Active' : 'Inactive' }}</td>
              <td class="n">@if (canManage()) { <app-button variant="stroked" icon="edit" (pressed)="edit(f)">Edit</app-button> }</td>
            </tr>
          }
        </tbody>
      </table>

      @if (canManage()) {
        @if (formOpen()) {
          <div class="form">
            <h3>{{ editingId() ? 'Edit firm' : 'Add firm' }}</h3>
            <div class="grid">
              <app-input [control]="name" label="Firm name" [required]="true" [maxLength]="200" />
              <app-input [control]="gst" label="GSTIN" placeholder="27ABCDE1234F1Z5" [maxLength]="15" />
              <app-input [control]="prefix" label="Invoice prefix" placeholder="e.g. SF" [required]="true" [maxLength]="6" />
              <app-input [control]="mobile" label="Phone" type="tel" [maxLength]="20" />
              <app-input [control]="email" label="E-mail" type="email" [maxLength]="255" />
              <app-input [control]="address" label="Address" [maxLength]="500" />
            </div>
            <label class="chk"><input type="checkbox" [formControl]="active" /> Active (offered when generating an invoice)</label>
            <div class="actions">
              <app-button variant="stroked" (pressed)="close()">Cancel</app-button>
              <app-button icon="save" [loading]="saving()" (pressed)="save()">Save firm</app-button>
            </div>
          </div>
        } @else {
          <div class="actions"><app-button variant="stroked" icon="add" (pressed)="add()">Add firm</app-button></div>
        }
      }
    </app-card>
  `,
  styles: [`
    :host { display:block; margin-bottom:16px; }
    .t { width:100%; border-collapse:collapse; font:400 17px var(--font-sans); }
    .t th { text-align:left; font:600 15px var(--font-sans); color:var(--content-muted); text-transform:uppercase; letter-spacing:.04em; padding:8px 10px; border-bottom:1px solid var(--surface-border); }
    .t td { padding:10px; border-bottom:1px solid var(--surface-border); vertical-align:top; } .t .n { text-align:right; }
    .off td { color:var(--content-muted); }
    .sub { font:400 15px var(--font-sans); color:var(--content-muted); } .mono { font-family:var(--font-mono, monospace); }
    .form { margin-top:16px; } .form h3 { font:600 18px var(--font-sans); margin:0 0 12px; }
    .grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:16px; }
    .chk { display:flex; gap:8px; align-items:center; font:400 16px var(--font-sans); margin-top:12px; }
    .actions { display:flex; gap:12px; justify-content:flex-end; margin-top:16px; }
    @media (max-width:860px){ .grid { grid-template-columns:1fr; } }
  `]
})
export class BillingFirms {
  private readonly billing = inject(BusinessBillingService);
  private readonly notify = inject(NotificationService);

  readonly firms = input<BillingFirm[]>([]);
  readonly defaultName = input<string>('');
  readonly defaultGst = input<string | null>(null);
  readonly canManage = input(false);
  /** A firm was added or edited — the parent reloads the list. */
  readonly changed = output<void>();

  protected readonly formOpen = signal(false);
  protected readonly editingId = signal<string | null>(null);
  protected readonly saving = signal(false);
  protected readonly name = new FormControl('', { nonNullable: true });
  protected readonly gst = new FormControl('', { nonNullable: true });
  protected readonly prefix = new FormControl('', { nonNullable: true });
  protected readonly mobile = new FormControl('', { nonNullable: true });
  protected readonly email = new FormControl('', { nonNullable: true });
  protected readonly address = new FormControl('', { nonNullable: true });
  protected readonly active = new FormControl(true, { nonNullable: true });

  protected add(): void { this.fill(null); }
  protected edit(f: BillingFirm): void { this.fill(f); }
  protected close(): void { this.formOpen.set(false); this.editingId.set(null); }

  private fill(f: BillingFirm | null): void {
    this.editingId.set(f?.id ?? null);
    this.name.setValue(f?.firmName ?? '');
    this.gst.setValue(f?.gstNumber ?? '');
    this.prefix.setValue(f?.invoicePrefix ?? '');
    this.mobile.setValue(f?.mobile ?? '');
    this.email.setValue(f?.email ?? '');
    this.address.setValue(f?.address ?? '');
    this.active.setValue(f?.active ?? true);
    this.formOpen.set(true);
  }

  protected save(): void {
    if (!this.name.value.trim() || !this.prefix.value.trim()) {
      this.notify.error('Firm name and invoice prefix are required.');
      return;
    }
    const body: BillingFirmRequest = {
      firmName: this.name.value.trim(), gstNumber: this.gst.value.trim().toUpperCase() || null,
      invoicePrefix: this.prefix.value.trim().toUpperCase(), mobile: this.mobile.value.trim() || null,
      email: this.email.value.trim() || null, address: this.address.value.trim() || null, active: this.active.value
    };
    const id = this.editingId();
    this.saving.set(true);
    (id ? this.billing.updateFirm(id, body) : this.billing.createFirm(body)).subscribe({
      next: (f) => { this.saving.set(false); this.notify.success(`Firm ${f.firmName} saved.`); this.close(); this.changed.emit(); },
      error: (e) => { this.saving.set(false); this.notify.error(e?.error?.message ?? 'Could not save the firm.'); }
    });
  }
}
