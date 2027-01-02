import { ewayBillNumberError } from './gst.util';

/** One consignor invoice typed on Quick Booking, kept as typed text. `eway` is its own E-Way Bill No. */
export interface InvoiceLine { no: string; value: string; eway?: string; }

/** The invoice's E-Way Bill No as sent: spaces dropped; '' when none typed. */
export function invoiceEway(l: InvoiceLine): string {
  return (l.eway ?? '').replace(/\s/g, '');
}

/** Owner rule (2027-01-02): an invoice over the company's E-Way Bill limit needs its own
 *  E-Way Bill No. Strictly over, as `EwayBillServiceImpl.isRequired`. */
export function invoiceEwayRequired(l: InvoiceLine, threshold: number | null): boolean {
  return threshold != null && Number(l.value) > threshold;
}

/** Inline error for a typed E-Way Bill No of the wrong length, else null. */
export function invoiceEwayError(l: InvoiceLine): string | null {
  const v = invoiceEway(l);
  return v ? ewayBillNumberError(v) : null;
}

/** Why an invoice row cannot be booked for its E-Way Bill No, or null. Mirrors
 *  `ShipmentServiceImpl.requireInvoiceEwayNumbers`; the server checks again. */
export function invoiceEwayReason(lines: InvoiceLine[], threshold: number | null): string | null {
  for (const l of lines.filter((x) => x.no.trim())) {
    const wrong = invoiceEwayError(l);
    if (wrong) return `Invoice ${l.no.trim()}: ${wrong}`;
    if (!invoiceEway(l) && invoiceEwayRequired(l, threshold)) {
      return `Invoice ${l.no.trim()} is ₹${Number(l.value).toLocaleString('en-IN')}: enter its E-Way Bill No.`;
    }
  }
  return null;
}

/** Server limit for the shipment's invoice number text. */
export const INVOICE_TEXT_MAX = 500;

/** Sum of the typed invoice values (blank or invalid = 0). */
export function invoiceTotal(lines: InvoiceLine[]): number {
  return lines.reduce((sum, l) => sum + (Number(l.value) > 0 ? Number(l.value) : 0), 0);
}

/** What the shipment stores as its invoice number: one invoice is just its number; several are
 *  "INV-1 (₹5,000), INV-2 (₹3,000)" so each value is kept. Rows with no number are left out. */
export function invoiceNumberText(lines: InvoiceLine[]): string | null {
  const filled = lines.filter((l) => l.no.trim());
  if (!filled.length) return null;
  if (filled.length === 1) return filled[0].no.trim();
  return filled.map((l) => {
    const v = Number(l.value);
    return v > 0 ? `${l.no.trim()} (₹${v.toLocaleString('en-IN')})` : l.no.trim();
  }).join(', ');
}
