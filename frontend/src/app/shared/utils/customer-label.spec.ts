import { describe, expect, it } from 'vitest';
import { customerLabel } from './customer-label';

describe('customerLabel', () => {
  it('puts the customer code first, then the name', () => {
    expect(customerLabel({ customerCode: 'TBB0012', displayName: 'Shree Traders' })).toBe('TBB0012 - Shree Traders');
  });
  it('shows only the name when there is no code', () => {
    expect(customerLabel({ customerCode: '', displayName: 'Shree Traders' })).toBe('Shree Traders');
  });
});
