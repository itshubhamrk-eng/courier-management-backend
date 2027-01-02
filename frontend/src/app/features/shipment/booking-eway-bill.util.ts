import { EwayBillBookingRequest, ShipmentItemRequest, SubSupplyType, SupplyType, TransactionType } from '@core/models/shipment.model';
import { ewayBillNumberError, gstinError, missingHsnReason } from './gst.util';

/** The E-Way Bill fields of the booking forms, as typed. */
export interface BookingEwayBillForm {
  ewayBillNumber?: string | null;
  ewayBillInvoiceNumber?: string | null;
  ewayBillInvoiceDate?: string | null;
  ewayBillConsignorGstin?: string | null;
  ewayBillConsigneeGstin?: string | null;
  ewayBillSupplyType?: string | null;
  ewayBillSubSupplyType?: string | null;
  ewayBillTransactionType?: string | null;
  ewayBillRemarks?: string | null;
}

const text = (v: string | null | undefined) => (v ?? '').trim();

/** The typed E-Way Bill No, spaces dropped. */
export function bookingEwayBillNumber(v: BookingEwayBillForm): string {
  return (v.ewayBillNumber ?? '').replace(/\s/g, '');
}

/** Null once nothing blocks booking, else why. The server checks it all again. */
export function bookingEwayBillReason(v: BookingEwayBillForm, open: boolean, mandatory: boolean,
                                      items: ShipmentItemRequest[], invoiceValue: number | null = null): string | null {
  const typed = open ? bookingEwayBillNumber(v) : '';
  if (typed) {
    const wrong = ewayBillNumberError(typed);
    if (wrong) return wrong;
  }
  if (!mandatory && !typed) return null;
  if (!open) return 'E-Way Bill is mandatory because invoice value exceeds the configured threshold — add one below.';
  if (!text(v.ewayBillInvoiceNumber)) return 'An E-Way Bill invoice number is required.';
  // Owner rule (2027-01-02): one invoice on these screens, so over the limit it needs its own
  // E-Way Bill No (mirrors `ShipmentServiceImpl.requireInvoiceEwayNumbers`).
  if (mandatory && !typed) {
    const amount = invoiceValue ? ` is ₹${invoiceValue.toLocaleString('en-IN')}` : ' is over the E-Way Bill limit';
    return `Invoice ${text(v.ewayBillInvoiceNumber)}${amount}: enter its E-Way Bill No.`;
  }
  if (!v.ewayBillInvoiceDate) return 'An E-Way Bill invoice date is required.';
  return gstinError(v.ewayBillConsignorGstin) ?? gstinError(v.ewayBillConsigneeGstin) ?? missingHsnReason(items, typed);
}

/** The request's `ewayBill` block; null when the section is closed or has no invoice. */
export function bookingEwayBill(v: BookingEwayBillForm, open: boolean, today: string): EwayBillBookingRequest | null {
  const invoiceNumber = text(v.ewayBillInvoiceNumber);
  if (!open || !invoiceNumber) return null;
  return {
    ewayBillNumber: bookingEwayBillNumber(v) || null,
    invoiceNumber,
    invoiceDate: v.ewayBillInvoiceDate || today,
    documentType: 'INVOICE',
    consignorGstin: text(v.ewayBillConsignorGstin) || null,
    consigneeGstin: text(v.ewayBillConsigneeGstin) || null,
    supplyType: (v.ewayBillSupplyType || null) as SupplyType | null,
    subSupplyType: (v.ewayBillSubSupplyType || null) as SubSupplyType | null,
    transactionType: (v.ewayBillTransactionType || null) as TransactionType | null,
    remarks: text(v.ewayBillRemarks) || null
  };
}
