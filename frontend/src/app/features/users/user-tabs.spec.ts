import { describe, expect, it } from 'vitest';
import { USER_TABS, placementOf } from './user-tabs';

describe('Users page tabs', () => {
  it('has a Vendor Users tab after the Hub one', () => {
    expect(USER_TABS.map((t) => t.label)).toEqual(
      ['Company Users', 'CP Users', 'Branch Users', 'Hub Users', 'Vendor Users']);
  });

  it('asks the server for VENDOR placement on the vendor tab', () => {
    expect(placementOf('vendor')).toBe('VENDOR');
    expect(placementOf('hub')).toBe('HUB');
  });
});
