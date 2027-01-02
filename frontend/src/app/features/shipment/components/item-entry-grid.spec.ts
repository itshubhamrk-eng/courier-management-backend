import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { hsnLooksValid, ItemEntryGrid, ItemRow } from './item-entry-grid';

interface Internals {
  patch(index: number, changes: Partial<ItemRow>): void;
  add(): void;
}

/**
 * The client-side preview mirror of the Pricing Engine's own
 * VolumetricCalculator/ChargeableWeightCalculator: volumetric = l*w*h/5000 per item
 * (multiplied by quantity), chargeable = max(actual, volumetric). The figures that
 * actually book still come from the server — this only checks the wizard shows the
 * right preview before that round-trip.
 */
describe('ItemEntryGrid — weight preview', () => {
  let fixture: ComponentFixture<ItemEntryGrid>;
  let internals: Internals;
  let weight: { actual: number; volumetric: number; chargeable: number };
  let items: unknown[];

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [ItemEntryGrid] });
    fixture = TestBed.createComponent(ItemEntryGrid);
    internals = fixture.componentInstance as unknown as Internals;
    // Subscribed before the first change detection so the initial emission (a blank
    // row) is captured too — `output()` does not replay past values to late subscribers.
    fixture.componentInstance.weightChange.subscribe((w) => (weight = w));
    fixture.componentInstance.itemsChange.subscribe((i) => (items = i));
    fixture.detectChanges();
  });

  it('an untouched starting row previews the default weight and is itself a real item', () => {
    // FALLBACK_DEFAULT_WEIGHT_KG (15) prefills every new row so the preview isn't a misleading
    // zero, and itemName defaults to 'Package' (a real value, not just a placeholder) so
    // an untouched row is exactly the "one implicit package" a single-item booking is —
    // it must survive to the emitted item list unedited, or nothing ever gets booked.
    expect(weight).toEqual({ actual: 15, volumetric: 0, chargeable: 15 });
    expect(items).toEqual([{
      itemName: 'Package', quantity: 1, weight: 15,
      lengthCm: null, widthCm: null, heightCm: null,
      declaredValue: null, fragile: false, dangerousGoods: false
    }]);
  });

  it('actual weight sums each row\'s own weight as-is, never multiplied by quantity', () => {
    internals.patch(0, { itemName: 'Box', quantity: 2, weight: 3 });
    fixture.detectChanges();

    expect(weight.actual).toBeCloseTo(3, 3);
  });

  it('volumetric weight is l×w×h/5000, and chargeable picks whichever is larger', () => {
    // 40×30×20 / 5000 = 4.8kg volumetric, above a 2kg actual weight.
    internals.patch(0, { itemName: 'Box', quantity: 1, weight: 2, lengthCm: 40, widthCm: 30, heightCm: 20 });
    fixture.detectChanges();

    expect(weight.actual).toBeCloseTo(2, 3);
    expect(weight.volumetric).toBeCloseTo(4.8, 3);
    expect(weight.chargeable).toBeCloseTo(4.8, 3);
  });

  it('a business customer\'s volume is l×w×h/27000 × CFT × boxes', () => {
    internals.patch(0, { itemName: 'Box', quantity: 2, weight: 1, lengthCm: 60, widthCm: 50, heightCm: 45 });
    fixture.componentRef.setInput('cft', 6);
    fixture.detectChanges();
    expect(weight.volumetric).toBeCloseTo(60, 3);
    fixture.componentRef.setInput('cft', 7);
    fixture.detectChanges();
    expect(weight.volumetric).toBeCloseTo(70, 3);
    expect(weight.chargeable).toBeCloseTo(70, 3);
  });

  it('a row missing any one dimension contributes no volumetric weight, same as a single parcel', () => {
    internals.patch(0, { itemName: 'Box', quantity: 1, weight: 5, lengthCm: 40, widthCm: 30, heightCm: null });
    fixture.detectChanges();

    expect(weight.volumetric).toBe(0);
    expect(weight.chargeable).toBeCloseTo(5, 3);
  });

  it('a row explicitly cleared to a blank name is dropped from the emitted item list', () => {
    // A freshly added row is NOT blank by default (see the test above) — this covers a
    // user deliberately clearing a row's name, e.g. mid-edit before typing a new one.
    internals.patch(0, { itemName: 'Box', quantity: 1, weight: 2 });
    internals.add();
    internals.patch(1, { itemName: '' });
    fixture.detectChanges();

    expect(items.length).toBe(1);
  });

  it('a row with weight cleared to null is dropped from the emitted item list', () => {
    internals.patch(0, { itemName: 'Box', quantity: 1, weight: 2 });
    internals.add();
    internals.patch(1, { weight: null });
    fixture.detectChanges();

    expect(items.length).toBe(1);
  });

  it('seeds the still-pristine first row from defaultWeightKg once the company setting resolves', () => {
    // Simulates the real timing: emptyRow() runs with the fallback constant at field-
    // initializer time, before a parent's [defaultWeightKg] binding (itself fed by an
    // async settings call) can resolve — the seeding effect must catch up afterwards.
    const f = TestBed.createComponent(ItemEntryGrid);
    let seeded: unknown[] = [];
    f.componentInstance.itemsChange.subscribe((i) => (seeded = i));
    f.componentRef.setInput('defaultWeightKg', 25);
    f.detectChanges();

    expect(seeded).toEqual([{
      itemName: 'Package', quantity: 1, weight: 25,
      lengthCm: null, widthCm: null, heightCm: null,
      declaredValue: null, fragile: false, dangerousGoods: false
    }]);
  });

  it('does not override a user-edited row once defaultWeightKg resolves', () => {
    // The seeding effect only touches a still-untouched default row.
    internals.patch(0, { itemName: 'Box', quantity: 1, weight: 7 });
    fixture.componentRef.setInput('defaultWeightKg', 25);
    fixture.detectChanges();

    expect(items).toEqual([{
      itemName: 'Box', quantity: 1, weight: 7,
      lengthCm: null, widthCm: null, heightCm: null,
      declaredValue: null, fragile: false, dangerousGoods: false
    }]);
  });

  it('re-seeds the untouched row when a business customer with its own minimum is picked, and back', () => {
    // Company default 15 kg, then a customer whose minimum is 5 kg, then no customer again.
    fixture.componentRef.setInput('defaultWeightKg', 15);
    fixture.detectChanges();
    fixture.componentRef.setInput('defaultWeightKg', 5);
    fixture.detectChanges();
    expect(weight).toEqual({ actual: 5, volumetric: 0, chargeable: 5 });

    fixture.componentRef.setInput('defaultWeightKg', 15);
    fixture.detectChanges();
    expect(weight).toEqual({ actual: 15, volumetric: 0, chargeable: 15 });
  });

  it('keeps a typed weight when the customer changes, but floors chargeable at the new minimum', () => {
    fixture.componentRef.setInput('defaultWeightKg', 15);
    fixture.detectChanges();
    internals.patch(0, { weight: 8 });
    fixture.componentRef.setInput('defaultWeightKg', 5);
    fixture.detectChanges();
    expect(weight).toEqual({ actual: 8, volumetric: 0, chargeable: 8 });

    fixture.componentRef.setInput('defaultWeightKg', 25);
    fixture.detectChanges();
    expect(weight).toEqual({ actual: 8, volumetric: 0, chargeable: 25 });
  });

  it('keeps a typed weight that equals the old prefill when the customer changes', () => {
    fixture.componentRef.setInput('defaultWeightKg', 15);
    fixture.detectChanges();
    internals.patch(0, { weight: 15 });
    fixture.componentRef.setInput('defaultWeightKg', 5);
    fixture.detectChanges();
    expect(weight).toEqual({ actual: 15, volumetric: 0, chargeable: 15 });
  });

  it('emits HSN, unit and tax rates once typed, and only those', () => {
    internals.patch(0, { hsnCode: ' 8471 ', quantityUnit: 'NOS', igstRate: 18 });
    fixture.detectChanges();
    expect(items).toEqual([{
      itemName: 'Package', quantity: 1, weight: 15,
      lengthCm: null, widthCm: null, heightCm: null,
      declaredValue: null, fragile: false, dangerousGoods: false,
      hsnCode: '8471', quantityUnit: 'NOS', igstRate: 18
    }]);
  });

  it('keeps GST data from the initial (edit) items', () => {
    fixture.componentRef.setInput('initial', [{ itemName: 'Laptop', quantity: 2, weight: 4, hsnCode: '847130',
      quantityUnit: 'NOS', taxableValue: 50000, cgstRate: 9, sgstRate: 9, invoiceNumber: 'INV-2' }]);
    fixture.detectChanges();
    expect(items).toEqual([expect.objectContaining({ hsnCode: '847130', taxableValue: 50000, cgstRate: 9,
      sgstRate: 9, quantityUnit: 'NOS', invoiceNumber: 'INV-2' })]);
  });
});

describe('hsnLooksValid', () => {
  it('takes blank or 4, 6 or 8 digits', () => {
    expect(hsnLooksValid('')).toBe(true);
    expect(hsnLooksValid(null)).toBe(true);
    expect(hsnLooksValid('8471')).toBe(true);
    expect(hsnLooksValid('847130')).toBe(true);
    expect(hsnLooksValid('84713010')).toBe(true);
    expect(hsnLooksValid('84713')).toBe(false);
    expect(hsnLooksValid('84a1')).toBe(false);
  });
});
