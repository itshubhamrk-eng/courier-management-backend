import { gstinCheckCharacter, gstinError, missingHsnReason } from './gst.util';

describe('gst.util', () => {
  it('accepts real-format GSTINs, URP and blank', () => {
    expect(gstinError('27AAPFU0939F1ZV')).toBeNull();
    expect(gstinError(' 29aagcb7383j1z4 ')).toBeNull();
    expect(gstinError('URP')).toBeNull();
    expect(gstinError('')).toBeNull();
    expect(gstinError(null)).toBeNull();
  });

  it('refuses a wrong check character and a bad shape', () => {
    expect(gstinError('27AAPFU0939F1ZA')).toContain('check character');
    expect(gstinError('27AAAAA0000A1Z5')).toContain('check character');
    expect(gstinError('27AAPFU0939F1Z')).toContain('15-character');
  });

  it('computes the check character the backend does', () => {
    expect(gstinCheckCharacter('27AAPFU0939F1Z')).toBe('V');
    expect(gstinCheckCharacter('29AAGCB7383J1Z')).toBe('4');
  });

  it('needs HSN on every line unless an E-Way Bill number is typed', () => {
    const items = [{ itemName: 'Laptop', weight: 2, hsnCode: '8471' }, { itemName: 'Bag', weight: 1 }];
    expect(missingHsnReason(items)).toContain('Bag');
    expect(missingHsnReason(items, '331000123456')).toBeNull();
    expect(missingHsnReason([items[0]])).toBeNull();
  });
});
