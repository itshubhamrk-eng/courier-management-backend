import { describe, expect, it } from 'vitest';
import { declaredValueFromItems } from './declared-value.util';

describe('declaredValueFromItems', () => {
  it('is the sum of the item Values when any item has one', () => {
    expect(declaredValueFromItems([{ declaredValue: 400 }, { declaredValue: 600 }], 50)).toBe(1000);
  });

  it('keeps the typed Declared Value when no item has a Value', () => {
    expect(declaredValueFromItems([{ declaredValue: null }, {}], 2500)).toBe(2500);
  });

  it('is empty when nothing was typed and no item has a Value', () => {
    expect(declaredValueFromItems([{ declaredValue: null }], null)).toBeNull();
  });
});
