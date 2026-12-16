import { describe, expect, it } from 'vitest';
import { invoiceNumberText, invoiceTotal } from './invoice-lines.util';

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
