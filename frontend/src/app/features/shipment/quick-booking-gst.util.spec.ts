import { ewayBillRequired, QuickEwayBill, quickEwayBillBlock, quickGstBlock, quickGstReason } from './quick-booking-gst.util';

const blank: QuickEwayBill = { ewayBillNumber: '', invoiceDate: '2026-12-19', consignorGstin: '', consigneeGstin: '', hsnCode: '' };

describe('quick-booking-gst.util', () => {
  it('needs an E-Way Bill only strictly above the threshold', () => {
    expect(ewayBillRequired(50000, 50000)).toBe(false);
    expect(ewayBillRequired(50000.01, 50000)).toBe(true);
    expect(ewayBillRequired(null, 50000)).toBe(false);
  });

  it('above the threshold asks for invoice, date and HSN, unless a 12 or 14 digit E-Way Bill number is typed', () => {
    expect(quickGstReason(true, [{ no: '', value: '' }], 60000, blank)).toContain('invoice number');
    expect(quickGstReason(true, [{ no: 'INV-1', value: '' }], 60000, blank)).toContain('HSN');
    expect(quickGstReason(true, [{ no: 'INV-1', value: '' }], 60000, { ...blank, hsnCode: '8471' })).toBeNull();
    expect(quickGstReason(true, [{ no: '', value: '' }], 60000, { ...blank, ewayBillNumber: '331000123456' })).toBeNull();
    expect(quickGstReason(true, [{ no: '', value: '' }], 60000, { ...blank, ewayBillNumber: '33100012345678' })).toBeNull();
    for (const wrong of ['3310', '3310001234567', '331000123456789']) {
      expect(quickGstReason(true, [{ no: '', value: '' }], 60000, { ...blank, ewayBillNumber: wrong })).toContain('12 or 14 digits');
    }
  });

  it('refuses a GSTIN typo and invoices that do not add up', () => {
    expect(quickGstReason(false, [], 100, { ...blank, consignorGstin: '27AAPFU0939F1ZA' })).toContain('check character');
    expect(quickGstReason(false, [{ no: 'A', value: '60' }, { no: 'B', value: '30' }], 100, blank)).toContain('add up');
    expect(quickGstReason(false, [{ no: 'A', value: '70' }, { no: 'B', value: '30' }], 100, blank)).toBeNull();
  });

  it('builds the gst and ewayBill blocks', () => {
    const lines = [{ no: ' INV-1 ', value: '700' }, { no: 'INV-2', value: '' }, { no: '', value: '5' }];
    const e = { ...blank, consignorGstin: '27aapfu0939f1zv' };
    expect(quickGstBlock(lines, e)).toEqual({
      invoices: [{ invoiceNumber: 'INV-1', invoiceDate: '2026-12-19', invoiceValue: 700 },
        { invoiceNumber: 'INV-2', invoiceDate: '2026-12-19', invoiceValue: null }],
      consignor: { gstin: '27AAPFU0939F1ZV' }, consignee: null,
    });
    expect(quickGstBlock([{ no: '', value: '' }], blank)).toBeNull();
    expect(quickEwayBillBlock(false, lines, e)).toBeNull();
    expect(quickEwayBillBlock(true, lines, e)?.invoiceNumber).toBe('INV-1');
    expect(quickEwayBillBlock(true, lines, e)?.consignorGstin).toBe('27AAPFU0939F1ZV');
  });
});

describe('quickEwayBillBlock with per-invoice E-Way Bill numbers', () => {
  const e = { ewayBillNumber: '', invoiceDate: '2027-01-02', consignorGstin: '', consigneeGstin: '', hsnCode: '8471' };

  it('shipment-level number blank: sends the first numbered invoice\'s bill, so the GSP makes none', () => {
    const b = quickEwayBillBlock(true, [{ no: 'INV-1', value: '30000' }, { no: 'INV-2', value: '62000', eway: '331000123456' }], e)!;
    expect(b.ewayBillNumber).toBe('331000123456');
    expect(b.invoiceNumber).toBe('INV-2');
    expect(quickEwayBillBlock(true, [{ no: 'INV-1', value: '62000', eway: '331000123456' }], { ...e, ewayBillNumber: '331000999999' })!.ewayBillNumber)
      .toBe('331000999999');
  });

  it('no invoice numbered: number stays null (GSP makes it after booking)', () => {
    const b = quickEwayBillBlock(true, [{ no: 'INV-1', value: '30000' }, { no: 'INV-2', value: '30000' }], e)!;
    expect(b.ewayBillNumber).toBeNull();
    expect(b.invoiceNumber).toBe('INV-1');
  });
});
