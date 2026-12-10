import { branchLabel, branchOption, isVendorBranch } from './branch-label.util';

describe('branch-label.util', () => {
  const branch = { id: 'b1', branchName: 'Pune Main', branchCode: 'PUNE_MAIN', branchType: 'BRANCH' };
  const vendor = { id: 'v1', branchName: 'Fast Couriers', branchCode: 'V-FAST', branchType: 'PICKUP_DELIVERY_PARTNER' };

  it('labels a branch with code and its user', () => {
    expect(branchLabel(branch)).toBe('Pune Main (PUNE_MAIN)');
    expect(branchLabel({ ...branch, branchUserName: 'Asha' })).toBe('Pune Main (PUNE_MAIN) · Asha');
  });

  it('recognises a vendor by its branch type', () => {
    expect(isVendorBranch(vendor)).toBe(true);
    expect(isVendorBranch(branch)).toBe(false);
  });

  it('hides vendors in an ordinary branch picker but keeps their label', () => {
    expect(branchOption(branch)).toEqual({ value: 'b1', label: 'Pune Main (PUNE_MAIN)' });
    expect(branchOption(vendor)).toEqual({ value: 'v1', label: 'Fast Couriers (V-FAST)', hidden: true });
  });

  it('offers vendors, labelled, where a vendor is a valid choice', () => {
    expect(branchOption(vendor, true)).toEqual({ value: 'v1', label: 'Fast Couriers (V-FAST) — Vendor' });
    expect(branchOption(branch, true)).toEqual({ value: 'b1', label: 'Pune Main (PUNE_MAIN)' });
  });
});
