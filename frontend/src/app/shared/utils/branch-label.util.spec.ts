import { branchLabel, branchOption, isVendorBranch, branchPrintName } from './branch-label.util';

describe('branch-label.util', () => {
  const cp = { id: 'c1', branchName: 'Bhosari', branchCode: 'CP-BHOSARI', branchType: 'CP' };
  const hub = { id: 'h1', branchName: 'Pune Hub', branchCode: 'HUB-PUNE', branchType: 'HUB' };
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

  it('offers only CP and Hub in a branch picker; others keep their label but are hidden', () => {
    expect(branchOption(cp)).toEqual({ value: 'c1', label: 'Bhosari (CP-BHOSARI)', hint: null });
    expect(branchOption(hub)).toEqual({ value: 'h1', label: 'Pune Hub (HUB-PUNE)', hint: null });
    expect(branchOption(branch)).toEqual({ value: 'b1', label: 'Pune Main (PUNE_MAIN)', hint: null, hidden: true });
    expect(branchOption(vendor)).toEqual({ value: 'v1', label: 'Fast Couriers (V-FAST)', hint: null, hidden: true });
  });

  it("puts the branch's own user in the hint, not the label", () => {
    expect(branchOption({ ...cp, branchUserName: 'Sudarshan Desai' }))
      .toEqual({ value: 'c1', label: 'Bhosari (CP-BHOSARI)', hint: 'Sudarshan Desai' });
  });

});

describe('branchLabel — person name hidden for hubs and repeats', () => {
  it('leaves the person off a hub', () => {
    expect(branchLabel({ branchName: 'PUNE', branchCode: 'HB-PUN', branchType: 'HUB', branchUserName: 'ASHWORT ALFRED' }))
      .toBe('PUNE (HB-PUN)');
  });

  it('leaves the person off when it repeats the branch name', () => {
    expect(branchLabel({ branchName: 'Ritesh Solapurkar', branchCode: 'VND-RITESH-SOLAPURKAR', branchType: 'PICKUP_DELIVERY_PARTNER', branchUserName: ' ritesh solapurkar ' }))
      .toBe('Ritesh Solapurkar (VND-RITESH-SOLAPURKAR)');
  });

  it('still shows the person of a CP', () => {
    expect(branchLabel({ branchName: 'AKLUJ', branchCode: 'CP-AKLJ', branchType: 'CP', branchUserName: 'Sudarshan Desai' }))
      .toBe('AKLUJ (CP-AKLJ) · Sudarshan Desai');
  });
});

describe('branchPrintName (manifest prints: no code)', () => {
  it('drops the (CODE) and keeps the person and city', () => {
    expect(branchPrintName({ branchName: 'Hyderabad Express Logistics', branchCode: 'VND-HYDERABAD-EXPRESS-LOGISTICS',
      branchType: 'PICKUP_DELIVERY_PARTNER', branchUserName: 'Naveen Vendor', city: 'Hyderabad' }))
      .toBe('Hyderabad Express Logistics · Naveen Vendor — Hyderabad');
  });

  it('hub: name and city only', () => {
    expect(branchPrintName({ branchName: 'PUNE', branchCode: 'HB-PUN', branchType: 'HUB', branchUserName: 'Ravi', city: 'Pune' }))
      .toBe('PUNE — Pune');
  });

  it('no city, no person: just the name', () => {
    expect(branchPrintName({ branchName: 'Mumbai', branchCode: 'MUM', city: null })).toBe('Mumbai');
  });
});
