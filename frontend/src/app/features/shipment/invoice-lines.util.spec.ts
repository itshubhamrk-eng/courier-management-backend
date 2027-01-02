import { describe, expect, it } from 'vitest';
import { invoiceNumberText, invoiceTotal, invoiceEwayReason } from './invoice-lines.util';

describe('invoice lines', () => {
  const lines = [{ no: 'INV-101', value: '5000' }, { no: ' INV-102 ', value: '3000.5' }, { no: '', value: '' }, { no: 'INV-103', value: '' }];
  it('adds up the invoice values', () => {
    expect(invoiceTotal(lines)).toBe(8000.5);
    expect(invoiceTotal([{ no: '', value: '' }])).toBe(0);
  });
  it('saves every invoice number with its value, skipping blank rows', () => {
    expect(invoiceNumberText(lines)).toBe('INV-101 (₹5,000), INV-102 (₹3,000.5), INV-103');
    expect(invoiceNumberText([{ no: '', value: '' }])).toBeNull();
  });
  it('a single invoice is just its number', () => {
    expect(invoiceNumberText([{ no: 'INV-9', value: '1200' }])).toBe('INV-9');
  });
});

describe('invoiceEwayReason (E-Way Bill No per invoice)', () => {
  it('needs a number only for an invoice strictly over the limit', () => {
    expect(invoiceEwayReason([{ no: 'INV-001', value: '62000' }], 49000)).toBe('Invoice INV-001 is ₹62,000: enter its E-Way Bill No.');
    expect(invoiceEwayReason([{ no: 'INV-001', value: '49000' }], 49000)).toBeNull();
    expect(invoiceEwayReason([{ no: 'INV-001', value: '62000', eway: '3310 0012 3456' }], 49000)).toBeNull();
    expect(invoiceEwayReason([{ no: '', value: '62000' }], 49000)).toBeNull();
    expect(invoiceEwayReason([{ no: 'INV-001', value: '62000' }], null)).toBeNull();
  });

  it('checks the length, below the limit too', () => {
    expect(invoiceEwayReason([{ no: 'A1', value: '10', eway: '12345' }], 49000)).toBe('Invoice A1: An E-Way Bill number is 12 or 14 digits.');
    expect(invoiceEwayReason([{ no: 'A1', value: '10', eway: '33100012345678' }], 49000)).toBeNull();
  });
});
