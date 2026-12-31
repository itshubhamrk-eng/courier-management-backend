import { describe, expect, it } from 'vitest';
import { chargesHidden, isTbbLabel } from './tbb.util';

describe('tbb.util', () => {
  it('reads the server flag for a hidden TBB row', () => {
    expect(chargesHidden({ chargesHidden: true })).toBe(true);
    expect(chargesHidden({ chargesHidden: false })).toBe(false);
    expect(chargesHidden({})).toBe(false);
    expect(chargesHidden(null)).toBe(false);
  });

  it('still recognises a TBB payment-mode label', () => {
    expect(isTbbLabel('To Be Billed (TBB)')).toBe(true);
    expect(isTbbLabel('Paid (PAID)')).toBe(false);
  });
});
