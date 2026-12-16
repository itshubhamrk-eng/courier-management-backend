/** One consignor invoice typed on Quick Booking. Both kept as typed text. */
export interface InvoiceLine { no: string; value: string; }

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
