import { EwayBillBookingRequest, ShipmentGstRequest } from '@core/models/shipment.model';
import { ewayBillNumberError, gstinError } from './gst.util';
import { InvoiceLine, invoiceEway, invoiceEwayReason } from './invoice-lines.util';

/** What Quick Booking's E-Way Bill block holds. */
export interface QuickEwayBill {
  ewayBillNumber: string;
  invoiceDate: string;
  consignorGstin: string;
  consigneeGstin: string;
  hsnCode: string;
}

/** Above the company's threshold (strictly greater, as `EwayBillServiceImpl.isRequired`). */
export function ewayBillRequired(declared: number | null, threshold: number | null): boolean {
  return declared != null && threshold != null && declared > threshold;
}

/** Why Quick Booking cannot book yet for its E-Way Bill / invoices, or null. UX only: the server re-checks. */
export function quickGstReason(required: boolean, invoices: InvoiceLine[], declared: number | null,
                               e: QuickEwayBill, threshold: number | null = null): string | null {
  const filled = invoices.filter((l) => l.no.trim());
  const valued = filled.filter((l) => Number(l.value) > 0);
  if (filled.length > 1 && valued.length === filled.length && declared != null) {
    const sum = valued.reduce((s, l) => s + Number(l.value), 0);
    if (Math.abs(sum - declared) > 0.005) return `The invoices add up to ₹${sum} but the Declared Value is ₹${declared}.`;
  }
  const gstin = gstinError(e.consignorGstin) ?? gstinError(e.consigneeGstin);
  if (gstin) return gstin;
  const perInvoice = invoiceEwayReason(invoices, threshold);
  if (perInvoice) return perInvoice;
  if (!required) return null;
  if (e.ewayBillNumber.trim()) {
    // 12 digits until 31 December 2026, 14 from 1 January 2027 (GSTN advisory, 4 Nov 2026).
    return ewayBillNumberError(e.ewayBillNumber);
  }
  if (!filled.length) return 'E-Way Bill needed: enter the invoice number.';
  if (!e.invoiceDate) return 'E-Way Bill needed: enter the invoice date.';
  if (!/^(\d{4}|\d{6}|\d{8})$/.test(e.hsnCode.trim())) return 'E-Way Bill needed: enter the HSN code (4, 6 or 8 digits).';
  return null;
}

/** The request's `gst` block: every typed invoice, and party GSTINs. Null when nothing was typed. */
export function quickGstBlock(invoices: InvoiceLine[], e: QuickEwayBill): ShipmentGstRequest | null {
  const list = invoices.filter((l) => l.no.trim()).map((l) => ({
    invoiceNumber: l.no.trim(),
    invoiceDate: e.invoiceDate || null,
    invoiceValue: Number(l.value) > 0 ? Number(l.value) : null,
    ...(invoiceEway(l) ? { ewayBillNumber: invoiceEway(l) } : {}),
  }));
  const consignor = e.consignorGstin.trim() ? { gstin: e.consignorGstin.trim().toUpperCase() } : null;
  const consignee = e.consigneeGstin.trim() ? { gstin: e.consigneeGstin.trim().toUpperCase() } : null;
  if (!list.length && !consignor && !consignee) return null;
  return { invoices: list, consignor, consignee };
}

/** The request's `ewayBill` block, only when one is required. Its invoice is the first typed one. */
export function quickEwayBillBlock(required: boolean, invoices: InvoiceLine[], e: QuickEwayBill): EwayBillBookingRequest | null {
  if (!required) return null;
  // Shipment-level number blank but an invoice already has its E-Way Bill: send that bill (and its
  // invoice) instead, so the GSP is not asked to make a second one. None numbered: GSP path as before.
  const typed = e.ewayBillNumber.trim();
  const numbered = typed ? undefined : invoices.find((l) => l.no.trim() && invoiceEway(l));
  const first = numbered ?? invoices.find((l) => l.no.trim());
  return {
    ewayBillNumber: typed || (numbered ? invoiceEway(numbered) : null),
    invoiceNumber: first?.no.trim() ?? '',
    invoiceDate: e.invoiceDate,
    documentType: 'INVOICE',
    consignorGstin: e.consignorGstin.trim().toUpperCase() || null,
    consigneeGstin: e.consigneeGstin.trim().toUpperCase() || null,
  };
}
