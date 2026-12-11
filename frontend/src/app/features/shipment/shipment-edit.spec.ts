import { describe, expect, it } from 'vitest';
import { editedInvoiceValue } from './shipment-edit';

describe('editedInvoiceValue', () => {
  it('mirrors Declared Value for a shipment booked with an Invoice Value', () => {
    expect(editedInvoiceValue(60000, 60000)).toBe(60000);
    expect(editedInvoiceValue(60000, 45000)).toBe(45000);
  });

  it('sends null (backend keeps the stored value) for a shipment booked without one', () => {
    expect(editedInvoiceValue(null, 60000)).toBeNull();
    expect(editedInvoiceValue(undefined, 60000)).toBeNull();
  });

  it('never sends zero when Declared Value is empty', () => {
    expect(editedInvoiceValue(60000, null)).toBeNull();
  });
});
