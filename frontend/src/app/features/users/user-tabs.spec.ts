import { USER_TABS } from './user-tabs';

describe('USER_TABS', () => {
  it('has a Vendor Users tab that lists users of vendor branches', () => {
    const vendor = USER_TABS.find((t) => t.key === 'vendor');
    expect(vendor?.label).toBe('Vendor Users');
    expect(vendor?.placement).toBe('VENDOR');
  });

  it('keeps the existing tabs, in order, each with its own placement', () => {
    expect(USER_TABS.map((t) => t.label)).toEqual(['Company Users', 'CP Users', 'Branch Users', 'Hub Users', 'Vendor Users']);
    expect(new Set(USER_TABS.map((t) => t.placement)).size).toBe(USER_TABS.length);
  });
});
