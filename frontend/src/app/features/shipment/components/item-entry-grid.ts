import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { MatIconModule } from '@angular/material/icon';
import { ShipmentItemRequest } from '@core/models/shipment.model';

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
}

const VOLUMETRIC_DIVISOR = 5000;
/** 30.48^3 — centimetres in one cubic foot. */
const CM3_PER_CUBIC_FOOT = 28316.846592;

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
    heightCm: null, declaredValue: null, fragile: false, dangerousGoods: false };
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
  /** CFT (kg per cubic foot) of the TBB customer being booked; volumetric weight is then
   *  cubic feet x CFT instead of cm3 / 5000. Null keeps the standard divisor. */
  readonly cft = input<number | null>(null);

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

  private seededDefaultWeight = false;

  constructor() {
    effect(() => {
      const initial = this.initial();
      if (initial?.length) {
        this.rows.set(initial.map((i) => ({
          itemName: i.itemName, quantity: i.quantity ?? 1, weight: i.weight,
          lengthCm: i.lengthCm ?? null, widthCm: i.widthCm ?? null, heightCm: i.heightCm ?? null,
          declaredValue: i.declaredValue ?? null, fragile: !!i.fragile, dangerousGoods: !!i.dangerousGoods
        })));
      }
    });

    // Re-seeds the still-pristine first row once the company's own default weight
    // arrives — `rows` is initialised eagerly with FALLBACK_DEFAULT_WEIGHT_KG (see
    // above), before `defaultWeightKg()` can resolve to the real, parent-bound value.
    // Runs at most once (`seededDefaultWeight`), and never in edit mode (`initial`).
    effect(() => {
      const def = this.defaultWeightKg();
      if (def == null || this.seededDefaultWeight || this.initial()?.length) return;
      this.seededDefaultWeight = true;
      const current = this.rows();
      if (current.length === 1 && current[0].itemName === 'Package'
          && current[0].weight === FALLBACK_DEFAULT_WEIGHT_KG) {
        this.rows.set([emptyRow(def)]);
      }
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
  protected num(e: Event): number | null {
    const v = (e.target as HTMLInputElement).value;
    return v === '' ? null : Number(v);
  }

  protected patch(index: number, changes: Partial<ItemRow>): void {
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
        declaredValue: r.declaredValue, fragile: r.fragile, dangerousGoods: r.dangerousGoods
      }));
  }
}

function round3(n: number): number { return Math.round(n * 1000) / 1000; }
