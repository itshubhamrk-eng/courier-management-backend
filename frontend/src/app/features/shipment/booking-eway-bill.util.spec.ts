import { BookingEwayBillForm, bookingEwayBill, bookingEwayBillReason } from './booking-eway-bill.util';

const form = (over: Partial<BookingEwayBillForm> = {}): BookingEwayBillForm => ({
  ewayBillNumber: '', ewayBillInvoiceNumber: 'INV-1', ewayBillInvoiceDate: '2026-12-21', ewayBillConsignorGstin: '',
  ewayBillConsigneeGstin: '', ewayBillSupplyType: 'OUTWARD', ewayBillSubSupplyType: 'SUPPLY',
  ewayBillTransactionType: 'REGULAR', ewayBillRemarks: '', ...over
});
const noHsn = [{ itemName: 'Box' }] as never[];

describe('bookingEwayBillReason', () => {
  it('a mandatory bill made here needs an HSN on every item; one whose number is typed does not', () => {
    expect(bookingEwayBillReason(form(), true, true, noHsn)).toMatch(/HSN/);
    expect(bookingEwayBillReason(form({ ewayBillNumber: '331000123456' }), true, true, noHsn)).toBeNull();
    expect(bookingEwayBillReason(form({ ewayBillNumber: ' 33100012345678 ' }), true, true, noHsn)).toBeNull();
  });

  it('checks a typed number, also when the bill is optional', () => {
    expect(bookingEwayBillReason(form({ ewayBillNumber: '12345' }), true, false, [])).toBe('An E-Way Bill number is 12 or 14 digits.');
    expect(bookingEwayBillReason(form({ ewayBillNumber: '331000123456', ewayBillInvoiceNumber: ' ' }), true, false, [])).toMatch(/invoice number/);
    expect(bookingEwayBillReason(form({ ewayBillInvoiceNumber: '' }), true, false, [])).toBeNull();
  });

  it('mandatory: the section must be open, with invoice number and date', () => {
    expect(bookingEwayBillReason(form(), false, true, [])).toMatch(/mandatory/);
    expect(bookingEwayBillReason(form({ ewayBillInvoiceNumber: '' }), true, true, [])).toMatch(/invoice number/);
    expect(bookingEwayBillReason(form({ ewayBillInvoiceDate: '' }), true, true, [])).toMatch(/invoice date/);
    expect(bookingEwayBillReason(form({ ewayBillConsignorGstin: 'bad' }), true, true, [])).toMatch(/GSTIN/);
  });
});

describe('bookingEwayBill', () => {
  it('sends the typed number', () => {
    expect(bookingEwayBill(form({ ewayBillNumber: ' 331000123456 ' }), true, '2026-12-21')).toMatchObject({ ewayBillNumber: '331000123456', invoiceNumber: 'INV-1' });
    expect(bookingEwayBill(form(), true, '2026-12-21')!.ewayBillNumber).toBeNull();
  });

  it('is left out when the section is closed or has no invoice', () => {
    expect(bookingEwayBill(form(), false, '2026-12-21')).toBeNull();
    expect(bookingEwayBill(form({ ewayBillInvoiceNumber: ' ' }), true, '2026-12-21')).toBeNull();
  });
});
