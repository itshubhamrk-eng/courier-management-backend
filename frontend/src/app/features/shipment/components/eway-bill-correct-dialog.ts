import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { FieldError } from '@core/models/api-response.model';
import { CorrectEwayBillRequest, EwayBillDetail, EwayBillDetailLine, EwayBillDetailParty, QUANTITY_UNITS } from '@core/models/shipment.model';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { EwayBillService } from '../eway-bill.service';
import { gstinError, normalizeGstin } from '../gst.util';

type PartyKey = 'consignor' | 'consignee';
type Draft = Pick<EwayBillDetail, 'version' | 'documentType' | 'documentNumber' | 'documentDate' | 'invoiceValue' | 'distance' | 'consignor' | 'consignee' | 'lines'>;

const PARTY_FIELDS: ReadonlyArray<{ key: keyof EwayBillDetailParty; label: string; max: number; error: string }> = [
  { key: 'gstin', label: 'GSTIN (blank if unregistered)', max: 15, error: 'Gstin' }, { key: 'name', label: 'Name', max: 150, error: 'Name' },
  { key: 'address', label: 'Address', max: 500, error: 'Address' }, { key: 'place', label: 'Place', max: 100, error: 'Place' },
  { key: 'pincode', label: 'Pincode', max: 6, error: 'Pincode' }, { key: 'stateCode', label: 'State code (first 2 digits of a GSTIN)', max: 2, error: 'StateCode' }
];
const RATES: ReadonlyArray<{ key: 'cgstRate' | 'sgstRate' | 'igstRate' | 'cessRate'; label: string }> = [
  { key: 'cgstRate', label: 'CGST %' }, { key: 'sgstRate', label: 'SGST %' }, { key: 'igstRate', label: 'IGST %' }, { key: 'cessRate', label: 'Cess %' }
];
/** Credit notes are left out: they are never sent automatically. */
const DOCUMENT_TYPES = [
  { value: 'INVOICE', label: 'Tax invoice' }, { value: 'BILL_OF_SUPPLY', label: 'Bill of supply' }, { value: 'DELIVERY_CHALLAN', label: 'Delivery challan' },
  { value: 'BILL_OF_ENTRY', label: 'Bill of entry' }, { value: 'OTHERS', label: 'Others' }
];

const blankLine = (): EwayBillDetailLine => ({ productName: '', hsnCode: '', quantity: 1, quantityUnit: 'NOS', taxableValue: null, cgstRate: null, sgstRate: null, igstRate: null, cessRate: null });

/**
 * Corrects a refused E-Way Bill that has no number yet, and sends it again. A correction is
 * saved even when the bill is refused once more, so the dialog then stays open with the new
 * reasons. Closes with true when anything was saved.
 */
@Component({
  selector: 'app-eway-bill-correct-dialog',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatDialogModule, UiButton, DecimalPipe],
  template: `
    <h2 mat-dialog-title>Correct E-Way Bill</h2>
    <mat-dialog-content>
      @if (message(); as m) { <p class="reason" role="alert">{{ m }}</p> }
      @if (draft(); as d) {
        @if (general().length) { <ul class="err">@for (e of general(); track e) { <li>{{ e }}</li> }</ul> }
        @for (w of warnings(); track w) { <p class="warn">{{ w }}</p> }

        <h3>Document</h3>
        <div class="grid">
          <label>Type
            <select name="documentType" (change)="set('documentType', val($event))">
              @for (t of documentTypes; track t.value) { <option [value]="t.value" [selected]="d.documentType === t.value">{{ t.label }}</option> }
            </select>@if (err('documentType'); as e) { <span class="err">{{ e }}</span> }</label>
          <label>Number<input name="documentNumber" maxlength="16" [value]="d.documentNumber ?? ''" (input)="set('documentNumber', val($event))" />
            @if (err('documentNumber'); as e) { <span class="err">{{ e }}</span> }</label>
          <label>Date<input name="documentDate" type="date" [value]="d.documentDate ?? ''" (input)="set('documentDate', val($event))" />
            @if (err('documentDate'); as e) { <span class="err">{{ e }}</span> }</label>
          <label>Invoice value<input name="invoiceValue" type="number" min="0" step="0.01" [value]="d.invoiceValue ?? ''" (input)="set('invoiceValue', num($event))" />
            @if (err('invoiceValue'); as e) { <span class="err">{{ e }}</span> }</label>
          <label>Distance (km, blank = worked out)<input name="distance" type="number" min="0" step="1" [value]="d.distance ?? ''" (input)="set('distance', num($event))" />
            @if (err('distance'); as e) { <span class="err">{{ e }}</span> }</label>
        </div>

        @for (p of parties; track p.key) {
          <h3>{{ p.label }}</h3>
          <div class="grid">
            @for (f of partyFields; track f.key) {
              <label>{{ f.label }}<input [name]="p.key + f.error" [attr.maxlength]="f.max" [value]="d[p.key][f.key] ?? ''" (input)="setParty(p.key, f.key, val($event))" />
                @if (err(p.key + f.error); as e) { <span class="err">{{ e }}</span> }</label>
            }
          </div>
        }

        <h3>Goods</h3>
        @if (err('lines'); as e) { <p class="err">{{ e }}</p> }
        @for (l of d.lines; track $index; let i = $index) {
          <div class="line">
            <label class="line__name">Product<input [name]="at(i, 'productName')" maxlength="150" [value]="l.productName ?? ''" (input)="setLine(i, 'productName', val($event))" />
              @if (err(at(i, 'productName')); as e) { <span class="err">{{ e }}</span> }</label>
            <label>HSN<input [name]="at(i, 'hsnCode')" maxlength="8" inputmode="numeric" [value]="l.hsnCode ?? ''" (input)="setLine(i, 'hsnCode', val($event))" />
              @if (err(at(i, 'hsnCode')); as e) { <span class="err">{{ e }}</span> }</label>
            <label>Quantity<input [name]="at(i, 'quantity')" type="number" min="0" step="0.001" [value]="l.quantity ?? ''" (input)="setLine(i, 'quantity', num($event))" />
              @if (err(at(i, 'quantity')); as e) { <span class="err">{{ e }}</span> }</label>
            <label>Unit
              <select [name]="at(i, 'quantityUnit')" (change)="setLine(i, 'quantityUnit', val($event) || null)">
                <option value="">—</option>
                @for (u of units(l); track u.code) { <option [value]="u.code" [selected]="l.quantityUnit === u.code">{{ u.label }}</option> }
              </select></label>
            <label>Taxable value<input [name]="at(i, 'taxableValue')" type="number" min="0" step="0.01" [value]="l.taxableValue ?? ''" (input)="setLine(i, 'taxableValue', num($event))" />
              @if (err(at(i, 'taxableValue')); as e) { <span class="err">{{ e }}</span> }</label>
            @for (r of rates; track r.key) {
              <label>{{ r.label }}<input [name]="at(i, r.key)" type="number" min="0" step="0.001" [value]="l[r.key] ?? ''" (input)="setLine(i, r.key, num($event))" />
                @if (err(at(i, r.key)); as e) { <span class="err">{{ e }}</span> }</label>
            }
            <button type="button" class="line__x" [attr.aria-label]="'Remove line ' + (i + 1)" [disabled]="d.lines.length === 1" (click)="removeLine(i)">×</button>
          </div>
        }
        <button type="button" class="add" (click)="addLine()">+ Add line</button>
        <p class="text-caption">Taxable value {{ taxable() | number: '1.2-2' }}. Tax amounts are worked out from the rates when saved.</p>
      } @else if (!message()) { <p>Loading…</p> }
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <app-button variant="stroked" [disabled]="busy()" (pressed)="ref.close(saved())">Close</app-button>
      <app-button [loading]="busy()" [disabled]="!draft()" (pressed)="save()">Save and send</app-button>
    </mat-dialog-actions>
  `,
  styles: [`
    mat-dialog-actions { gap:8px; }
    h3 { font:600 16px var(--font-sans); margin:16px 0 8px; }
    .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(190px,1fr)); gap:10px; align-items:start; }
    .line { position:relative; display:grid; grid-template-columns:repeat(auto-fit,minmax(105px,1fr)); gap:8px; align-items:start;
      padding:10px 40px 10px 10px; margin-bottom:8px; border:1px solid var(--surface-border); border-radius:10px; }
    .line__name { grid-column:span 2; }
    .line__x { position:absolute; top:8px; right:8px; width:26px; height:26px; border:0; border-radius:8px; background:var(--danger-bg); color:var(--danger); cursor:pointer; }
    .line__x:disabled { opacity:.4; cursor:not-allowed; }
    label { display:flex; flex-direction:column; gap:3px; font-size:14px; color:var(--content-muted); min-width:0; }
    input, select { height:36px; min-width:0; padding:0 8px; border:1px solid var(--surface-border); border-radius:8px; background:var(--surface); color:var(--content-fg); }
    .err { color:var(--danger); font-size:13px; margin:0; }
    .reason { padding:8px 12px; border-radius:8px; background:var(--danger-bg); color:var(--danger); margin:0 0 8px; }
    .warn { padding:8px 12px; border-radius:8px; background:var(--warning-50, #fff4e5); color:var(--warning-700, #8a4b00); margin:0 0 8px; }
    .add { border:1px dashed var(--surface-border); background:transparent; border-radius:8px; padding:6px 12px; cursor:pointer; color:var(--brand-600); }
  `]
})
export class EwayBillCorrectDialog implements OnInit {
  protected readonly ref = inject(MatDialogRef<EwayBillCorrectDialog, boolean>);
  private readonly data = inject<{ id: string }>(MAT_DIALOG_DATA);
  private readonly bills = inject(EwayBillService);

  protected readonly parties: ReadonlyArray<{ key: PartyKey; label: string }> = [{ key: 'consignor', label: 'Sender' }, { key: 'consignee', label: 'Receiver' }];
  protected readonly partyFields = PARTY_FIELDS;
  protected readonly rates = RATES;
  protected readonly documentTypes = DOCUMENT_TYPES;

  protected readonly draft = signal<Draft | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly warnings = signal<string[]>([]);
  protected readonly busy = signal(false);
  protected readonly saved = signal(false);
  private readonly errors = signal<Readonly<Record<string, string>>>({});

  ngOnInit(): void {
    this.bills.detail(this.data.id).subscribe({
      next: (d) => this.show(d),
      error: (e: HttpErrorResponse) => this.message.set(e.error?.message ?? 'Could not read the E-Way Bill.')
    });
  }

  private show(d: EwayBillDetail): void {
    this.draft.set({
      version: d.version, documentType: d.documentType, documentNumber: d.documentNumber, documentDate: d.documentDate, invoiceValue: d.invoiceValue,
      distance: d.distance, consignor: d.consignor, consignee: d.consignee, lines: d.lines.length ? d.lines : [blankLine()]
    });
    this.message.set(d.lastError ?? null);
    this.warnings.set(d.warnings.map((w) => w.message));
    this.showErrors(d.errors);
  }

  /** `consignee.pincode` (a request error) and `consigneePincode` (a check) are the same field here. */
  private showErrors(errors: ReadonlyArray<FieldError>): void {
    const byField: Record<string, string> = {};
    for (const e of errors) {
      const field = e.field.replace(/^(consignor|consignee)\.(\w)/, (_, party: string, first: string) => party + first.toUpperCase());
      byField[field] = byField[field] ? `${byField[field]} ${e.message}` : e.message;
    }
    this.errors.set(byField);
  }

  protected err(field: string): string | null { return this.errors()[field] ?? null; }
  protected at(i: number, key: string): string { return `lines[${i}].${key}`; }

  /** Errors with no input of their own here, so that none is lost. */
  protected general(): string[] {
    const count = this.draft()?.lines.length ?? 0;
    const known = new Set(['documentType', 'documentNumber', 'documentDate', 'invoiceValue', 'distance', 'lines',
      ...this.parties.flatMap((p) => PARTY_FIELDS.map((f) => p.key + f.error)),
      ...Array.from({ length: count }, (_, i) => ['productName', 'hsnCode', 'quantity', 'taxableValue', ...RATES.map((r) => r.key)].map((k) => this.at(i, k))).flat()]);
    return Object.entries(this.errors()).filter(([field]) => !known.has(field)).map(([, m]) => m);
  }

  protected val(e: Event): string { return (e.target as HTMLInputElement | HTMLSelectElement).value; }
  protected num(e: Event): number | null { const v = this.val(e); return v === '' ? null : Number(v); }

  protected set<K extends keyof Draft>(key: K, v: Draft[K]): void { this.draft.update((d) => d && { ...d, [key]: v }); }

  protected setParty(party: PartyKey, key: keyof EwayBillDetailParty, v: string): void {
    this.draft.update((d) => {
      if (!d) return d;
      const next = { ...d[party], [key]: v };
      const gstin = normalizeGstin(v);
      // A GSTIN names its state.
      if (key === 'gstin' && gstin.length === 15 && !gstinError(gstin)) next.stateCode = gstin.slice(0, 2);
      return { ...d, [party]: next };
    });
  }

  protected setLine(i: number, key: keyof EwayBillDetailLine, v: string | number | null): void {
    this.draft.update((d) => d && { ...d, lines: d.lines.map((l, j) => (j === i ? { ...l, [key]: v } : l)) });
  }
  protected addLine(): void { this.draft.update((d) => d && { ...d, lines: [...d.lines, blankLine()] }); this.errors.set({}); }
  protected removeLine(i: number): void { this.draft.update((d) => d && { ...d, lines: d.lines.filter((_, j) => j !== i) }); this.errors.set({}); }

  protected units(l: EwayBillDetailLine): ReadonlyArray<{ code: string; label: string }> {
    return !l.quantityUnit || QUANTITY_UNITS.some((u) => u.code === l.quantityUnit) ? QUANTITY_UNITS : [{ code: l.quantityUnit, label: l.quantityUnit }, ...QUANTITY_UNITS];
  }
  protected taxable(): number { return (this.draft()?.lines ?? []).reduce((sum, l) => sum + (Number(l.taxableValue) || 0), 0); }

  protected save(): void {
    const d = this.draft();
    if (!d || this.busy()) return;
    this.busy.set(true);
    const party = (p: EwayBillDetailParty): EwayBillDetailParty => ({ ...p, gstin: normalizeGstin(p.gstin) || null, pincode: (p.pincode ?? '').trim(), stateCode: (p.stateCode ?? '').trim() });
    const body: CorrectEwayBillRequest = {
      ...d, documentNumber: (d.documentNumber ?? '').trim(), consignor: party(d.consignor), consignee: party(d.consignee),
      lines: d.lines.map((l) => ({ ...l, hsnCode: (l.hsnCode ?? '').trim() || null }))
    };
    this.bills.correct(this.data.id, body).subscribe({
      next: (after) => {
        this.busy.set(false);
        this.saved.set(true);
        if (after.ewayBillNumber || after.status !== 'FAILED') { this.ref.close(true); return; }
        this.show(after);
      },
      error: (e: HttpErrorResponse) => {
        this.busy.set(false);
        this.showErrors((e.error?.errors as FieldError[] | undefined) ?? []);
        this.message.set(e.error?.message ?? 'Could not save the correction.');
      }
    });
  }
}
