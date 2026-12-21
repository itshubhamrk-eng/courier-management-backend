import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { NotificationService } from '@core/services/notification.service';
import { gstinError, normalizeGstin } from '@features/shipment/gst.util';
import { EwayBillConsignor, EwayBillConsignorRequest, EwayBillConsignorService } from '../ewaybill-consignor.service';

interface Draft extends EwayBillConsignorRequest { id: string | null; }

const blankDraft = (): Draft => ({ id: null, gstin: '', name: '', authorised: false, authorisedOn: null, authorisedNote: null, eInvoiceEnabled: false });

/** Customers who authorised the company to make E-Way Bills for them (COMPANY_ADMIN only). */
@Component({
  selector: 'app-ewaybill-consignors',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  template: `
    <div class="ec">
      <div class="ec__head">
        <span class="text-caption">Customers for automatic E-Way Bills</span>
        @if (!draft()) { <button type="button" class="ec__add" (click)="draft.set(blank())">+ Add customer</button> }
      </div>
      @for (c of rows(); track c.id) {
        <div class="ec__row">
          <span class="ec__who"><strong>{{ c.name }}</strong><span class="mono">{{ c.gstin }}</span></span>
          <span [class.ok]="c.authorised">{{ c.authorised ? 'Authorised on ' + (c.authorisedOn | date: 'd MMM yyyy') : 'Not authorised' }}</span>
          <span>@if (c.eInvoiceEnabled) { <span class="tag" title="Tax-invoice bills must come from this customer's e-invoices">E-invoice</span> }</span>
          <button type="button" class="ec__edit" (click)="edit(c)">Edit</button>
        </div>
      } @empty { <span class="text-caption">None yet.</span> }
      <span class="text-caption">Bills are made automatically only for customers ticked here. Keep their written authorisation on file.</span>

      @if (draft(); as d) {
        <div class="ec__card">
          <div class="ec__grid">
            <label>GSTIN<input name="gstin" maxlength="15" [value]="d.gstin" (input)="set({ gstin: val($event) })" />
              @if (gstinErr(d.gstin); as e) { <span class="err">{{ e }}</span> }</label>
            <label>Name<input name="name" maxlength="150" [value]="d.name" (input)="set({ name: val($event) })" /></label>
          </div>
          <label class="ec__check"><input name="authorised" type="checkbox" [checked]="d.authorised" (change)="set({ authorised: on($event) })" />
            <span>Has authorised us in writing to make E-Way Bills</span></label>
          @if (d.authorised) {
            <div class="ec__grid">
              <label>Authorised on<input name="authorisedOn" type="date" [value]="d.authorisedOn ?? ''" (input)="set({ authorisedOn: val($event) || null })" />
                @if (!d.authorisedOn) { <span class="err">Enter the date of the authorisation.</span> }</label>
              <label>Note (letter number, who signed)<input name="authorisedNote" maxlength="500" [value]="d.authorisedNote ?? ''" (input)="set({ authorisedNote: val($event) })" /></label>
            </div>
          }
          <label class="ec__check"><input name="eInvoiceEnabled" type="checkbox" [checked]="d.eInvoiceEnabled" (change)="set({ eInvoiceEnabled: on($event) })" />
            <span>Uses e-invoicing (their tax-invoice bills come from the e-invoice; the desk types the number)</span></label>
          <div class="ec__foot">
            <button type="button" class="ec__edit" [disabled]="saving()" (click)="draft.set(null)">Cancel</button>
            <button type="button" class="ec__save" [disabled]="saving() || !valid(d)" (click)="save()">{{ saving() ? 'Saving…' : 'Save' }}</button>
          </div>
        </div>
      }
    </div>
  `,
  styles: [`
    .ec{margin-top:12px;padding-top:12px;border-top:1px solid var(--surface-border);display:flex;flex-direction:column;gap:8px}
    .ec__head{display:flex;justify-content:space-between;align-items:center;gap:8px}
    .ec__add{border:1px dashed var(--surface-border);background:transparent;border-radius:8px;padding:4px 10px;cursor:pointer;color:var(--brand-600)}
    .ec__row{display:grid;grid-template-columns:minmax(0,2fr) minmax(0,1.4fr) 90px auto;gap:8px;align-items:center;padding:8px 10px;border:1px solid var(--surface-border);border-radius:10px;font-size:14px}
    .ec__who{display:flex;flex-direction:column;overflow-wrap:anywhere}
    .mono{font:500 13px var(--font-mono, ui-monospace);color:var(--content-muted)}
    .ok{color:var(--success-700, #146c3c)}
    .tag{padding:1px 8px;border-radius:6px;font-weight:600;font-size:12px;background:var(--warning-50, #fff4e5);color:var(--warning-700, #8a4b00)}
    .ec__card{border:1px solid var(--surface-border);border-radius:10px;padding:10px;display:flex;flex-direction:column;gap:8px}
    .ec__grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:8px;align-items:start}
    .ec__grid label{display:flex;flex-direction:column;gap:2px;font-size:13px;color:var(--content-muted)}
    .ec__grid input{height:34px;padding:0 8px;border:1px solid var(--surface-border);border-radius:8px;background:var(--surface);color:var(--content-fg)}
    .ec__check{display:flex;gap:8px;align-items:center}
    .ec__foot{display:flex;justify-content:flex-end;gap:8px}
    .ec__edit{height:32px;padding:0 12px;border:1px solid var(--surface-border);border-radius:8px;background:transparent;color:var(--content-fg);cursor:pointer}
    .ec__save{height:34px;padding:0 14px;border-radius:8px;border:0;background:var(--brand-600);color:#fff;cursor:pointer}
    .ec__save:disabled{opacity:.5;cursor:not-allowed}
    .err{color:var(--danger);font-size:12px}
  `]
})
export class EwayBillConsignors implements OnInit {
  private readonly service = inject(EwayBillConsignorService);
  private readonly notify = inject(NotificationService);

  protected readonly rows = signal<EwayBillConsignor[]>([]);
  protected readonly draft = signal<Draft | null>(null);
  protected readonly saving = signal(false);
  protected readonly blank = blankDraft;

  ngOnInit(): void { this.load(); }

  private load(): void {
    this.service.list().subscribe({
      next: (rows) => this.rows.set(rows),
      error: () => { /* COMPANY_ADMIN only; nothing to show otherwise. */ }
    });
  }

  protected val(e: Event): string { return (e.target as HTMLInputElement).value; }
  protected on(e: Event): boolean { return (e.target as HTMLInputElement).checked; }
  protected gstinErr(v: string): string | null {
    return normalizeGstin(v) === 'URP' ? 'An unregistered customer needs no entry here.' : gstinError(v);
  }
  protected set(change: Partial<Draft>): void { this.draft.update((d) => d && { ...d, ...change }); }
  protected edit(c: EwayBillConsignor): void { this.draft.set({ ...c }); }

  protected valid(d: Draft): boolean {
    return !!d.gstin.trim() && !this.gstinErr(d.gstin) && !!d.name.trim() && (!d.authorised || !!d.authorisedOn);
  }

  protected save(): void {
    const d = this.draft();
    if (!d || this.saving() || !this.valid(d)) return;
    const body: EwayBillConsignorRequest = {
      gstin: normalizeGstin(d.gstin), name: d.name.trim(), authorised: d.authorised, authorisedOn: d.authorisedOn,
      authorisedNote: d.authorisedNote?.trim() || null, eInvoiceEnabled: d.eInvoiceEnabled
    };
    this.saving.set(true);
    (d.id ? this.service.update(d.id, body) : this.service.create(body)).subscribe({
      next: (r) => { this.saving.set(false); this.draft.set(null); this.notify.success(`${r.name} saved.`); this.load(); },
      error: (e: HttpErrorResponse) => { this.saving.set(false); this.notify.error(e.error?.message ?? 'Could not save the customer.'); }
    });
  }
}
