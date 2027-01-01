import { describe, expect, it } from 'vitest';
import { editMinWeightKg, editedInvoiceValue, editedPackageCount } from './shipment-edit';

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

describe('editedPackageCount', () => {
  it('follows the items: 112 cut to 12 saves 12', () => {
    expect(editedPackageCount([{ quantity: 12 }], 112)).toBe(12);
  });

  it('adds up every item row', () => {
    expect(editedPackageCount([{ quantity: 3 }, { quantity: 4 }], 1)).toBe(7);
  });

  it('keeps the stored count when there are no items', () => {
    expect(editedPackageCount([], 5)).toBe(5);
  });

  it('never sends less than one', () => {
    expect(editedPackageCount([], null)).toBe(1);
  });
});

describe('editMinWeightKg', () => {
  it('floors the item grid at the minimum the server prices this shipment at (its customer\'s own)', () => {
    expect(editMinWeightKg(5, 15)).toBe(5);
    expect(editMinWeightKg(25, 15)).toBe(25);
  });

  it('falls back to the company default until the shipment says otherwise', () => {
    expect(editMinWeightKg(null, 15)).toBe(15);
    expect(editMinWeightKg(undefined, 15)).toBe(15);
    expect(editMinWeightKg(undefined, null)).toBeNull();
  });
});
