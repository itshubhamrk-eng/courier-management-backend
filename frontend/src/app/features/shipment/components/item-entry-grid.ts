import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { QUANTITY_UNITS, ShipmentItemRequest } from '@core/models/shipment.model';

/** One editable row, kept as a plain object rather than a FormArray — the grid is small
 *  (a handful of packages per shipment) and the host only ever wants the finished list. */
export interface ItemRow {
  itemName: string;
  quantity: number;
  weight: number | null;
  lengthCm: number | null;
  widthCm: number | null;
  heightCm: number | null;
  declaredValue: number | null;
  fragile: boolean;
  dangerousGoods: boolean;
  /** GST data for the E-Way Bill — kept on every row (hidden unless `gst` is on) so an
   *  edit round-trips what was booked. */
  hsnCode: string | null;
  quantityUnit: string | null;
  taxableValue: number | null;
  cgstRate: number | null;
  sgstRate: number | null;
  igstRate: number | null;
  cessRate: number | null;
  invoiceNumber: string | null;
}

/** The GST fields of an item request, all null when absent. */
const NO_GST = { hsnCode: null, quantityUnit: null, taxableValue: null, cgstRate: null, sgstRate: null,
  igstRate: null, cessRate: null, invoiceNumber: null } as const;

/** 4, 6 or 8 digits — what the backend accepts. Blank is fine (only an E-Way Bill needs it). */
export function hsnLooksValid(hsn: string | null | undefined): boolean {
  const v = (hsn ?? '').trim();
  return v === '' || /^(\d{4}|\d{6}|\d{8})$/.test(v);
}

const VOLUMETRIC_DIVISOR = 5000;
/** Cubic centimetres in a cubic foot as the business counts it: 30 × 30 × 30. */
const CM3_PER_CUBIC_FOOT = 27000;
/** CFT of a business (TBB) customer that has none of its own — the server's `Customer.DEFAULT_CFT`. */
export const DEFAULT_CFT = 6;

/** Used only until the company's own `defaultChargeableWeightKg` (Company Settings →
 *  Shipment) loads — see the `defaultWeightKg` input below. */
const FALLBACK_DEFAULT_WEIGHT_KG = 15;

function emptyRow(weightKg: number = FALLBACK_DEFAULT_WEIGHT_KG): ItemRow {
  // itemName defaults to a real value, not '' — toRequests() below filters out any row
  // with a blank name (it can't book a nameless package), and an unedited default row
  // is exactly the "one implicit package" case CreateShipmentRequest's own docs describe.
  // An empty string here silently dropped every never-touched default row from the
  // request instead.
  return { itemName: 'Package', quantity: 1, weight: weightKg, lengthCm: null, widthCm: null,
    heightCm: null, declaredValue: null, fragile: false, dangerousGoods: false, ...NO_GST };
}

/**
 * The packed item grid — one row per package, add/remove freely. Weight/volumetric/
 * chargeable shown here are a **client-side preview only**, using the same formula the
 * Pricing Engine's `VolumetricCalculator`/`ChargeableWeightCalculator` apply
 * (`volumetric = l*w*h/5000 * quantity`, `chargeable = max(actual, volumetric)`) — the
 * figures that actually book come back from the server in Step 3. `weight` itself is the
 * row's own total, entered directly — not multiplied by `quantity` the way L/W/H are.
 */
@Component({
  selector: 'app-item-entry-grid',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, MatIconModule],
  template: `
    <div class="ieg">
      <div class="ieg__table">
        <div class="ieg__head">
          <span>Item</span><span>Qty</span><span>Weight (kg)</span><span>L (cm)</span>
          <span>W (cm)</span><span>H (cm)</span><span>Value</span><span></span>
        </div>
        @for (row of rows(); track $index) {
          <div class="ieg__row">
            <input class="ieg__i" placeholder="Package" [attr.aria-label]="'Item, row ' + ($index + 1)" [value]="row.itemName" (input)="patch($index, { itemName: input($event) })" />
            <input class="ieg__i ieg__i--n" type="number" min="1" [attr.aria-label]="'Quantity, row ' + ($index + 1)" [value]="row.quantity" (input)="patch($index, { quantity: num($event) || 1 })" />
            <input class="ieg__i ieg__i--n" type="number" step="0.001" min="0.001" [attr.aria-label]="'Weight (kg), row ' + ($index + 1)" [value]="row.weight"
                   (input)="patch($index, { weight: num($event) })" />
            <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0.01" [attr.aria-label]="'Length (cm), row ' + ($index + 1)" [value]="row.lengthCm" (input)="patch($index, { lengthCm: num($event) })" />
            <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0.01" [attr.aria-label]="'Width (cm), row ' + ($index + 1)" [value]="row.widthCm" (input)="patch($index, { widthCm: num($event) })" />
            <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0.01" [attr.aria-label]="'Height (cm), row ' + ($index + 1)" [value]="row.heightCm" (input)="patch($index, { heightCm: num($event) })" />
            <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" [attr.aria-label]="'Value, row ' + ($index + 1)" [value]="row.declaredValue" (input)="patch($index, { declaredValue: num($event) })" />
            <button type="button" class="ieg__del" (click)="remove($index)" [disabled]="rows().length === 1" aria-label="Remove item">
              <mat-icon>delete</mat-icon>
            </button>
          </div>
          @if (gst()) {
            <div class="ieg__gst">
              <label class="ieg__g">HSN
                <input class="ieg__i" inputmode="numeric" maxlength="8" placeholder="e.g. 8471" [class.ieg__i--bad]="!hsnOk(row.hsnCode)"
                       [attr.aria-label]="'HSN code, row ' + ($index + 1)" [value]="row.hsnCode ?? ''" (input)="patch($index, { hsnCode: text($event) })" /></label>
              <label class="ieg__g">Unit
                <select class="ieg__i" [attr.aria-label]="'Quantity unit, row ' + ($index + 1)" [value]="row.quantityUnit ?? ''" (change)="patch($index, { quantityUnit: text($event) })">
                  <option value="">—</option>
                  @for (u of units; track u.code) { <option [value]="u.code" [selected]="u.code === row.quantityUnit">{{ u.code }} · {{ u.label }}</option> }
                </select></label>
              <label class="ieg__g">Taxable value
                <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" [attr.aria-label]="'Taxable value, row ' + ($index + 1)" [value]="row.taxableValue" (input)="patch($index, { taxableValue: num($event) })" /></label>
              <label class="ieg__g">CGST %
                <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" max="100" [attr.aria-label]="'CGST rate, row ' + ($index + 1)" [value]="row.cgstRate" (input)="patch($index, { cgstRate: num($event) })" /></label>
              <label class="ieg__g">SGST %
                <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" max="100" [attr.aria-label]="'SGST rate, row ' + ($index + 1)" [value]="row.sgstRate" (input)="patch($index, { sgstRate: num($event) })" /></label>
              <label class="ieg__g">IGST %
                <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" max="100" [attr.aria-label]="'IGST rate, row ' + ($index + 1)" [value]="row.igstRate" (input)="patch($index, { igstRate: num($event) })" /></label>
              <label class="ieg__g">Cess %
                <input class="ieg__i ieg__i--n" type="number" step="0.01" min="0" [attr.aria-label]="'Cess rate, row ' + ($index + 1)" [value]="row.cessRate" (input)="patch($index, { cessRate: num($event) })" /></label>
              @if (invoiceNumbers().length > 1) {
                <label class="ieg__g">Invoice
                  <select class="ieg__i" [attr.aria-label]="'Invoice, row ' + ($index + 1)" (change)="patch($index, { invoiceNumber: text($event) })">
                    <option value="">—</option>
                    @for (n of invoiceNumbers(); track n) { <option [value]="n" [selected]="n === row.invoiceNumber">{{ n }}</option> }
                  </select></label>
              }
            </div>
            @if (taxMix(row)) { <div class="ieg__warn">Use IGST alone, or CGST + SGST — not both.</div> }
          }
        }
      </div>

      <div class="ieg__toolbar">
        <button type="button" class="ieg__add" (click)="add()"><mat-icon>add</mat-icon> Add item</button>
        <div class="ieg__extra"><ng-content /></div>
      </div>

      <div class="ieg__summary">
        <span>Packages: <strong>{{ totalQuantity() }}</strong></span>
        <span>Actual Weight: <strong>{{ actualWeight() | number: '1.3-3' }} kg</strong></span>
        @if (cft(); as k) {
          <span>Cubic Feet: <strong>{{ cubicFeet() | number: '1.3-3' }}</strong></span>
          <span>CFT Weight <span class="ieg__muted">({{ cubicFeet() | number: '1.3-3' }} × {{ k }})</span>: <strong>{{ volumetricWeight() | number: '1.3-3' }} kg</strong></span>
        } @else {
          <span>Volumetric Weight: <strong>{{ volumetricWeight() | number: '1.3-3' }} kg</strong></span>
        }
        <span class="ieg__summary-main">Chargeable Weight: <strong>{{ chargeableWeight() | number: '1.3-3' }} kg</strong></span>
      </div>
    </div>
  `,
  styles: [`
    .ieg { display:flex; flex-direction:column; gap:12px; }
    .ieg__muted { color:var(--content-muted); font-weight:400; }
    .ieg__table { border:1px solid var(--surface-border); border-radius:var(--r-field); overflow:auto; }
    .ieg__head, .ieg__row { display:grid; grid-template-columns:1.6fr .7fr 1fr 1fr 1fr 1fr 1fr 40px; gap:8px; align-items:center; padding:8px 10px; min-width:640px; }
    .ieg__head { background:var(--surface-muted); font:600 15px var(--font-sans); color:var(--content-muted); }
    .ieg__row { border-top:1px solid var(--surface-border); }
    .ieg__gst { display:grid; grid-template-columns:repeat(auto-fit, minmax(110px, 1fr)); gap:8px; padding:0 10px 10px; min-width:640px; }
    .ieg__g { display:flex; flex-direction:column; gap:2px; font:500 13px var(--font-sans); color:var(--content-muted); }
    .ieg__i--bad { border-color:var(--danger); }
    .ieg__warn { padding:0 10px 8px; color:var(--danger); font:500 13px var(--font-sans); }
    .ieg__i { height:36px; padding:0 8px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:8px; font:400 16px var(--font-sans); color:var(--content-fg); width:100%; min-width:0; }
    .ieg__i--n { text-align:right; }
    .ieg__i:focus { outline:0; border-color:var(--brand-500); }
    .ieg__del { border:0; background:transparent; cursor:pointer; color:var(--content-muted); display:flex; padding:6px; border-radius:8px; }
    .ieg__del:hover:not(:disabled) { background:var(--danger-bg); color:var(--danger); }
    .ieg__del:disabled { opacity:.35; cursor:not-allowed; }
    .ieg__toolbar { display:flex; align-items:flex-end; justify-content:space-between; gap:16px; flex-wrap:wrap; }
    .ieg__add { align-self:flex-start; display:inline-flex; align-items:center; gap:6px; height:36px; padding:0 14px;
      border:1px dashed var(--surface-border); border-radius:var(--r-field); background:transparent; color:var(--brand-600);
      font:600 16px var(--font-sans); cursor:pointer; }
    .ieg__add:hover { background:var(--brand-50); }
    .ieg__extra { display:flex; gap:16px; flex-wrap:wrap; }
    .ieg__extra:empty { display:none; }
    .ieg__summary { display:flex; gap:24px; flex-wrap:wrap; padding:12px 16px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-muted); }
    .ieg__summary strong { color:var(--content-fg); font-weight:700; }
    .ieg__summary-main strong { color:var(--brand-600); }
  `]
})
export class ItemEntryGrid {
  /** Prefill for edit mode. */
  readonly initial = input<ShipmentItemRequest[] | null>(null);

  /** Company Settings → Shipment → default chargeable weight. Arrives after this
   *  component's fields already initialised with `FALLBACK_DEFAULT_WEIGHT_KG`, so it
   *  is applied via `effect()`, not read at construction time. */
  readonly defaultWeightKg = input<number | null>(null);
  /** CFT of the TBB customer being booked; volumetric weight is then L × B × H / 27000 × CFT
   *  instead of / 5000. Null (no business customer) keeps the standard divisor. */
  readonly cft = input<number | null>(null);
  /** Show the HSN / unit / taxable value / tax rate line under each row (E-Way Bill data). */
  readonly gst = input(false);
  /** The booking's invoice numbers; with two or more, each row picks which invoice it is on. */
  readonly invoiceNumbers = input<string[]>([]);

  protected readonly units = QUANTITY_UNITS;

  readonly itemsChange = output<ShipmentItemRequest[]>();
  readonly weightChange = output<{ actual: number; volumetric: number; chargeable: number }>();
  readonly packagesChange = output<number>();

  protected readonly rows = signal<ItemRow[]>([emptyRow()]);

  /** Number of Packages is not typed in — it's the sum of every row's quantity,
   *  so the header field is a display of this grid rather than a second source of truth. */
  protected readonly totalQuantity = computed(() =>
    this.rows().reduce((sum, r) => sum + (r.quantity || 1), 0));

  // Weight (kg) is the row's own total, not a per-unit figure — unlike the L/W/H fields
  // below, it is never multiplied by quantity.
  protected readonly actualWeight = computed(() =>
    this.rows().reduce((sum, r) => sum + (r.weight ?? 0), 0));

  /** Total cubic feet of every package (L × B × H in cm, times quantity) — what a TBB
   *  customer's CFT multiplies to give the CFT weight. */
  protected readonly cubicFeet = computed(() =>
    this.rows().reduce((sum, r) => {
      if (!r.lengthCm || !r.widthCm || !r.heightCm) return sum;
      return sum + (r.lengthCm * r.widthCm * r.heightCm) / CM3_PER_CUBIC_FOOT * (r.quantity || 1);
    }, 0));

  protected readonly volumetricWeight = computed(() =>
    this.rows().reduce((sum, r) => {
      if (!r.lengthCm || !r.widthCm || !r.heightCm) return sum;
      const cft = this.cft();
      const divisor = cft && cft > 0 ? CM3_PER_CUBIC_FOOT / cft : VOLUMETRIC_DIVISOR;
      const v = (r.lengthCm * r.widthCm * r.heightCm) / divisor;
      return sum + v * (r.quantity || 1);
    }, 0));

  // Mirrors the backend's real pricing floor (CompanySettings.defaultChargeableWeightKg,
  // enforced authoritatively in ShipmentServiceImpl/PricingEngineImpl) so the live preview
  // matches what booking actually charges: a 10kg parcel previews (and prices) at the
  // company's 15kg minimum, a 16kg one previews at its own 16kg. Only floors once the real
  // setting has loaded — `defaultWeightKg() == null` means "not loaded yet", not "no floor",
  // so it must not fall back to FALLBACK_DEFAULT_WEIGHT_KG (a prefill constant, not a floor).
  protected readonly chargeableWeight = computed(() => {
    const raw = Math.max(this.actualWeight(), this.volumetricWeight());
    const floor = this.defaultWeightKg();
    return floor == null ? raw : Math.max(raw, floor);
  });

  /** Set once the user types any row's weight: from then on a default change never re-seeds,
   *  even when the typed weight equals the old prefill. */
  private weightTyped = false;
  /** The weight the untouched first row was last prefilled with. */
  private seededWeight: number = FALLBACK_DEFAULT_WEIGHT_KG;

  constructor() {
    effect(() => {
      const initial = this.initial();
      if (initial?.length) {
        this.rows.set(initial.map((i) => ({
          itemName: i.itemName, quantity: i.quantity ?? 1, weight: i.weight,
          lengthCm: i.lengthCm ?? null, widthCm: i.widthCm ?? null, heightCm: i.heightCm ?? null,
          declaredValue: i.declaredValue ?? null, fragile: !!i.fragile, dangerousGoods: !!i.dangerousGoods,
          hsnCode: i.hsnCode ?? null, quantityUnit: i.quantityUnit ?? null, taxableValue: i.taxableValue ?? null,
          cgstRate: i.cgstRate ?? null, sgstRate: i.sgstRate ?? null, igstRate: i.igstRate ?? null,
          cessRate: i.cessRate ?? null, invoiceNumber: i.invoiceNumber ?? null
        })));
      }
    });

    // Re-seeds the still-pristine first row whenever the default weight changes — first
    // when the company's own default arrives (`rows` is initialised eagerly with
    // FALLBACK_DEFAULT_WEIGHT_KG, before `defaultWeightKg()` can resolve), then when a
    // business customer with its own minimum chargeable weight is picked or dropped. A
    // weight the user typed is never touched (the row is pristine only while it still
    // holds the last seeded value), and edit mode (`initial`) is never re-seeded.
    effect(() => {
      const def = this.defaultWeightKg();
      if (def == null || this.initial()?.length) return;
      const current = untracked(() => this.rows());
      if (def !== this.seededWeight && !this.weightTyped && current.length === 1
          && current[0].itemName === 'Package' && current[0].weight === this.seededWeight) {
        this.rows.set([emptyRow(def)]);
      }
      this.seededWeight = def;
    });

    effect(() => { this.itemsChange.emit(this.toRequests()); });
    effect(() => { this.packagesChange.emit(this.totalQuantity()); });
    effect(() => {
      this.weightChange.emit({
        actual: round3(this.actualWeight()), volumetric: round3(this.volumetricWeight()),
        chargeable: round3(this.chargeableWeight())
      });
    });
  }

  protected input(e: Event): string { return (e.target as HTMLInputElement).value; }
  /** Trimmed text, null when blank. */
  protected text(e: Event): string | null {
    const v = (e.target as HTMLInputElement | HTMLSelectElement).value.trim();
    return v === '' ? null : v;
  }
  protected hsnOk(hsn: string | null): boolean { return hsnLooksValid(hsn); }
  protected taxMix(r: ItemRow): boolean {
    return !!r.igstRate && (!!r.cgstRate || !!r.sgstRate);
  }
  protected num(e: Event): number | null {
    const v = (e.target as HTMLInputElement).value;
    return v === '' ? null : Number(v);
  }

  protected patch(index: number, changes: Partial<ItemRow>): void {
    if ('weight' in changes) this.weightTyped = true;
    const next = this.rows().slice();
    next[index] = { ...next[index], ...changes };
    this.rows.set(next);
  }

  protected add(): void {
    this.rows.set([...this.rows(), emptyRow(this.defaultWeightKg() ?? FALLBACK_DEFAULT_WEIGHT_KG)]);
  }
  protected remove(index: number): void {
    if (this.rows().length === 1) return;
    this.rows.set(this.rows().filter((_, i) => i !== index));
  }

  private toRequests(): ShipmentItemRequest[] {
    return this.rows()
      .filter((r) => r.itemName.trim() && r.weight != null && r.weight > 0)
      .map((r) => ({
        itemName: r.itemName.trim(), quantity: r.quantity || 1, weight: r.weight as number,
        lengthCm: r.lengthCm, widthCm: r.widthCm, heightCm: r.heightCm,
        declaredValue: r.declaredValue, fragile: r.fragile, dangerousGoods: r.dangerousGoods,
        ...gstFields(r)
      }));
  }
}

/** Only the GST fields that hold a value, so a booking with no GST data sends what it always did. */
function gstFields(r: ItemRow): Partial<ShipmentItemRequest> {
  const out: Partial<ShipmentItemRequest> = {};
  const hsn = r.hsnCode?.trim();
  if (hsn) out.hsnCode = hsn;
  if (r.quantityUnit) out.quantityUnit = r.quantityUnit;
  if (r.taxableValue != null) out.taxableValue = r.taxableValue;
  if (r.cgstRate != null) out.cgstRate = r.cgstRate;
  if (r.sgstRate != null) out.sgstRate = r.sgstRate;
  if (r.igstRate != null) out.igstRate = r.igstRate;
  if (r.cessRate != null) out.cessRate = r.cessRate;
  if (r.invoiceNumber) out.invoiceNumber = r.invoiceNumber;
  return out;
}

function round3(n: number): number { return Math.round(n * 1000) / 1000; }
