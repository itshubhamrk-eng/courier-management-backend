import { ShipmentItemRequest, SubSupplyType, SupplyType, TransactionType } from '@core/models/shipment.model';

/** Mirrors backend `com.courier.shared.gst.Gstin`. UX only: the server re-checks. */
const GSTIN_SHAPE = /^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$/;
const CODE_POINTS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ';

export function normalizeGstin(raw: string | null | undefined): string {
  return (raw ?? '').trim().toUpperCase();
}

/** The 15th character a GSTIN must end with (mod-36 over the first 14). */
export function gstinCheckCharacter(first14: string): string {
  let sum = 0;
  for (let i = 0; i < 14; i++) {
    const value = CODE_POINTS.indexOf(first14[i]);
    const product = value * (i % 2 === 0 ? 1 : 2);
    sum += Math.floor(product / 36) + (product % 36);
  }
  return CODE_POINTS[(36 - (sum % 36)) % 36];
}

/** Blank, "URP" (unregistered) or a GSTIN with the right shape and check character. */
export function gstinError(raw: string | null | undefined): string | null {
  const v = normalizeGstin(raw);
  if (v === '' || v === 'URP') return null;
  if (!GSTIN_SHAPE.test(v)) return `${v} is not a 15-character GSTIN.`;
  if (gstinCheckCharacter(v.slice(0, 14)) !== v[14]) return `${v} has a wrong check character; check for a typo.`;
  return null;
}

export function ewayBillNumberError(raw: string): string | null {
  return /^(\d{12}|\d{14})$/.test(raw.trim()) ? null : 'An E-Way Bill number is 12 or 14 digits.';
}

/** An E-Way Bill this system makes needs an HSN code on every line; not when the
 *  consignor's E-Way Bill number is typed instead. Mirrors `ShipmentServiceImpl.requireHsnForEwayBill`. */
export function missingHsnReason(items: ShipmentItemRequest[], ewayBillNumber?: string | null): string | null {
  if ((ewayBillNumber ?? '').trim()) return null;
  const missing = items.filter((i) => !(i.hsnCode ?? '').trim()).map((i) => i.itemName);
  return missing.length ? `Every item needs an HSN code for the E-Way Bill (missing on: ${missing.join(', ')}).` : null;
}

export const SUPPLY_TYPES: ReadonlyArray<{ value: SupplyType; label: string }> = [
  { value: 'OUTWARD', label: 'Outward' }, { value: 'INWARD', label: 'Inward' },
];

export const SUB_SUPPLY_TYPES: ReadonlyArray<{ value: SubSupplyType; label: string }> = [
  { value: 'SUPPLY', label: 'Supply' }, { value: 'JOB_WORK', label: 'Job work' },
  { value: 'JOB_WORK_RETURNS', label: 'Job work returns' }, { value: 'SALES_RETURN', label: 'Sales return' },
  { value: 'FOR_OWN_USE', label: 'For own use' }, { value: 'EXHIBITION_OR_FAIRS', label: 'Exhibition or fairs' },
  { value: 'LINE_SALES', label: 'Line sales' }, { value: 'RECIPIENT_NOT_KNOWN', label: 'Recipient not known' },
  { value: 'SKD_CKD_LOTS', label: 'SKD/CKD/Lots' }, { value: 'IMPORT', label: 'Import' },
  { value: 'EXPORT', label: 'Export' }, { value: 'OTHERS', label: 'Others' },
];

export const TRANSACTION_TYPES: ReadonlyArray<{ value: TransactionType; label: string }> = [
  { value: 'REGULAR', label: 'Regular' }, { value: 'BILL_TO_SHIP_TO', label: 'Bill to - ship to' },
  { value: 'BILL_FROM_DISPATCH_FROM', label: 'Bill from - dispatch from' },
  { value: 'COMBINATION', label: 'Combination of both' },
];
